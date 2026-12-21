#!/usr/bin/env python3
"""Build the ja-model-v2 release pack for GPT-SoVITS Japanese clone.

Inputs (already converted on desktop / in CI):
  --tts-models DIR   Genie convert_to_onnx output for official base
                     weights s1v3.ckpt + s2Gv2ProPlus.pth
                     (t2s_*, vits_*, prompt_encoder_* files)
  --hubert-dir DIR   chinese-hubert-base.onnx +
                     chinese-hubert-base_weights_fp16.bin
                     (GenieData from Genie-TTS HF repo)
  --speaker FILE     speaker_encoder.onnx (fp32, GenieData)
  --ort-jni FILE     libonnxruntime4j_jni.so arm64 from
                     onnxruntime-android 1.28.0 AAR
  --ort-core FILE    libonnxruntime.so arm64 from the same AAR
                     (own ORT core; SONAME/NEEDED renamed to
                     libort-ja-core.so so it coexists with
                     sherpa-onnx's bundled 1.28.2 core)
  --out DIR          staging dir for release assets

Outputs: all model files + ja_manifest.json (external-initializer
map for Kotlin addExternalInitializers, plus a "files" array of
name/size/sha256 for every other asset) + speaker_encoder
externalized to fp16 bin (halves 185MB -> 93MB, embedding cosine
0.999996 measured). JaModel.kt downloads ja_manifest.json first
and verifies against "files", so CI conversion hashes need not
match any local build; its hardcoded list is fallback only.

CI hosting plan (workflow, not in repo checkout): a manual
workflow_dispatch job installs python + Genie-TTS (pip, pinned),
downloads official GPT-SoVITS base weights + GenieData hubert/
speaker from HuggingFace, runs Genie convert_to_onnx, runs this
script, then `gh release create ja-model-v2 --latest=false` with
the staging files (or `gh release upload --clobber` if it exists).
Conversion of .ckpt/.pth loads pickle weights: only from the
official GPT-SoVITS release, in CI, never on device.
"""
import argparse
import hashlib
import json
import os
import shutil
import sys

try:
    import onnx
    import numpy as np
    from onnx import numpy_helper
except ImportError:
    sys.exit("needs: pip install onnx numpy")

# onnx file -> (bin file, bin dtype). Proto external offsets are in
# fp32 byte space even for fp16 bins (Genie layout).
MODEL_BINS = {
    "t2s_encoder_fp32.onnx": ("t2s_encoder_fp32.bin", "fp32"),
    "t2s_first_stage_decoder_fp32.onnx": ("t2s_shared_fp16.bin", "fp16"),
    "t2s_stage_decoder_fp32.onnx": ("t2s_shared_fp16.bin", "fp16"),
    "vits_fp32.onnx": ("vits_fp16.bin", "fp16"),
    "prompt_encoder_fp32.onnx": ("prompt_encoder_fp16.bin", "fp16"),
    "chinese-hubert-base.onnx": ("chinese-hubert-base_weights_fp16.bin", "fp16"),
    "speaker_encoder.onnx": ("speaker_encoder_fp16.bin", "fp16"),
}


def externalize_speaker(src, out_onnx, out_bin):
    """fp32 initializers -> dense fp16 bin, proto offsets fp32 space."""
    m = onnx.load(src)
    off = 0
    with open(out_bin, "wb") as f:
        for t in m.graph.initializer:
            if t.data_type != onnx.TensorProto.FLOAT:
                continue
            arr = numpy_helper.to_array(t).astype(np.float16)
            f.write(arr.tobytes())
            length = arr.size * 4
            t.raw_data = b""
            del t.float_data[:]
            t.data_location = onnx.TensorProto.EXTERNAL
            del t.external_data[:]
            for k, v in [("location", "speaker_encoder_fp32.bin"),
                         ("offset", str(off)), ("length", str(length))]:
                e = t.external_data.add()
                e.key, e.value = k, v
            off += length
    # Serialize directly: onnx.save validates external offsets
    # against the fp16 file size and rejects the fp32-space layout.
    with open(out_onnx, "wb") as f:
        f.write(m.SerializeToString())


def manifest_entry(onnx_path, bin_name, bin_dtype):
    m = onnx.load(onnx_path, load_external_data=False)
    tensors = []
    for t in m.graph.initializer:
        if t.data_location != onnx.TensorProto.EXTERNAL:
            continue
        ext = {e.key: e.value for e in t.external_data}
        tensors.append([
            t.name,
            int(ext.get("offset", "0")),
            int(ext.get("length", "0")),
            list(t.dims),
        ])
    return {"bin": bin_name, "bin_dtype": bin_dtype, "tensors": tensors}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tts-models", required=True)
    ap.add_argument("--hubert-dir", required=True)
    ap.add_argument("--speaker", required=True)
    ap.add_argument("--ort-jni", required=True)
    ap.add_argument("--ort-core", required=True)
    ap.add_argument("--out", required=True)
    args = ap.parse_args()
    os.makedirs(args.out, exist_ok=True)

    for name in os.listdir(args.tts_models):
        shutil.copy(os.path.join(args.tts_models, name),
                    os.path.join(args.out, name))
    for name in ("chinese-hubert-base.onnx",
                 "chinese-hubert-base_weights_fp16.bin"):
        shutil.copy(os.path.join(args.hubert_dir, name),
                    os.path.join(args.out, name))
    externalize_speaker(
        args.speaker,
        os.path.join(args.out, "speaker_encoder.onnx"),
        os.path.join(args.out, "speaker_encoder_fp16.bin"))
    # Own ORT core + JNI, SONAME/NEEDED renamed (equal length) so
    # the pair loads independently of sherpa's 1.28.2 core, whose
    # OrtGetApiBase@@VERS_1.28.2 cannot satisfy the JNI lib's
    # VERS_1.28.0 need (device dlopen failure 2026-12-21).
    for src, name in ((args.ort_core, "libonnxruntime.so"),
                      (args.ort_jni, "libonnxruntime4j_jni.so")):
        data = open(src, "rb").read()
        assert data.count(b"libonnxruntime.so") == 1, name
        data = data.replace(b"libonnxruntime.so", b"libort-ja-core.so")
        with open(os.path.join(args.out, name), "wb") as f:
            f.write(data)

    manifest = {"models": {}}
    for onnx_name, (bin_name, dtype) in MODEL_BINS.items():
        manifest["models"][onnx_name] = manifest_entry(
            os.path.join(args.out, onnx_name), bin_name, dtype)
    # "files": authoritative size/sha256 for JaModel verification.
    # ja_manifest.json itself is excluded (it cannot hash itself);
    # the app sanity-parses it instead.
    files = []
    for name in sorted(os.listdir(args.out)):
        if name == "ja_manifest.json":
            continue
        p = os.path.join(args.out, name)
        files.append({
            "name": name,
            "size": os.path.getsize(p),
            "sha256": hashlib.sha256(open(p, "rb").read()).hexdigest(),
        })
    manifest["files"] = files
    with open(os.path.join(args.out, "ja_manifest.json"), "w") as f:
        json.dump(manifest, f, separators=(",", ":"))

    total = 0
    for name in sorted(os.listdir(args.out)):
        p = os.path.join(args.out, name)
        size = os.path.getsize(p)
        total += size
        sha = hashlib.sha256(open(p, "rb").read()).hexdigest()
        print(f"{name} {size} {sha}")
    print(f"TOTAL {total} bytes ({total / 1024 / 1024:.1f} MB)")


if __name__ == "__main__":
    main()
