#!/usr/bin/env python3
"""Build the ja-model-v3 release pack for GPT-SoVITS Japanese clone.

v3 memory fix (device OOM on v2, 2026-12-21): v2 shipped fp16
weight bins and the app expanded them to fp32 Java direct buffers
for addExternalInitializers; ORT then copied them again. Desktop
hubert alone peaked at 1161MB RSS that way. v3 ships ready-to-load
ONNX graphs with external data files and the app only calls
createSession(path) -- zero Java-side weight expansion:

  hubert/prompt/t2s_enc/t2s decoders: dynamic int8 quantization
    (MatMul/Gemm) after a pre-transpose pass (t2s linear weights
    sit behind Transpose nodes and the quantizer skips those;
    pre-transposing took t2s_shared 274MB -> 75MB). The two t2s
    decoders quantize to identical data, shared as one file.
  vits/speaker (Conv-heavy, dynamic int8 cannot quantize Conv):
    fp16 initializers + Cast-to-fp32 nodes (238->120MB, 175->89MB).

Measured desktop (4s reference, full pipeline, python baseline
~124MB included): peak RSS 796MB vs 906MB for int8+fp32 vits/
speaker and >1.4GB for the v2 expansion path; Japanese output
back-transcribes perfectly with Whisper. Pack download ~461MB
(v2 was 617MB). Old-pack files are not reused (new names), so
existing users re-download the smaller pack once; the app deletes
v2 files after v3 is ready.

Inputs:
  --tts-models DIR   Genie convert_to_onnx output (t2s_*, vits_*,
                     prompt_encoder_* fp16-bin layout)
  --hubert-dir DIR   chinese-hubert-base.onnx + fp16 bin
  --speaker FILE     speaker_encoder.onnx (fp32 internal)
  --ort-jni/--ort-core  arm64 libs from onnxruntime-android AAR
  --out DIR          staging dir for release assets

Outputs: q8/f16c onnx + .data files, ORT libs (SONAME renamed),
ja_manifest.json with "files" (name/size/sha256) for JaModel
verification; "models" kept as {} for parser compatibility.
"""
import argparse
import gc
import hashlib
import os
import shutil
import sys

try:
    import numpy as np
    import onnx
    from onnx import TensorProto, helper, numpy_helper
    from onnxruntime.quantization import QuantType, quantize_dynamic
except ImportError:
    sys.exit("needs: pip install onnx numpy onnxruntime")


def fp16_to_fp32_file(src, dst):
    raw = np.memmap(src, dtype=np.float16, mode="r")
    with open(dst, "wb") as f:
        for i in range(0, raw.size, 1 << 20):
            f.write(raw[i:i + (1 << 20)].astype(np.float32).tobytes())


def fp32_external(onnx_path, bin16, work, name):
    """Rewrite a Genie fp16-bin model as fp32 external-data model.

    bin16=None means weights are internal fp32 (speaker) or the
    bin is already fp32 (t2s_encoder, handled by caller copy).
    Returns path of <name>_fp32.onnx in work.
    """
    out_onnx = os.path.join(work, name + "_fp32.onnx")
    bin_name = name + "_fp32.bin"
    if bin16 is None:
        m = onnx.load(onnx_path)
        off = 0
        with open(os.path.join(work, bin_name), "wb") as f:
            for t in m.graph.initializer:
                if t.data_type != TensorProto.FLOAT:
                    continue
                arr = numpy_helper.to_array(t)
                f.write(arr.tobytes())
                t.raw_data = b""
                del t.float_data[:]
                t.data_location = TensorProto.EXTERNAL
                del t.external_data[:]
                for k, v in [("location", bin_name), ("offset", str(off)),
                             ("length", str(arr.nbytes))]:
                    e = t.external_data.add()
                    e.key, e.value = k, v
                off += arr.nbytes
        with open(out_onnx, "wb") as f:
            f.write(m.SerializeToString())
        del m
    else:
        fp16_to_fp32_file(bin16, os.path.join(work, bin_name))
        m = onnx.load(onnx_path, load_external_data=False)
        for t in m.graph.initializer:
            for e in t.external_data:
                if e.key == "location":
                    e.value = bin_name
        onnx.save(m, out_onnx)
        del m
    gc.collect()
    return out_onnx


def pretranspose(src, dst):
    """Fold Transpose(initializer) feeding MatMul/Gemm into a
    pre-transposed initializer so dynamic quantization sees it."""
    m = onnx.load(src)
    inits = {t.name: t for t in m.graph.initializer}
    producers = {}
    for n in m.graph.node:
        for o in n.output:
            producers[o] = n
    new_inits = []
    for n in m.graph.node:
        if n.op_type not in ("MatMul", "Gemm") or len(n.input) < 2:
            continue
        prod = producers.get(n.input[1])
        if prod is None or prod.op_type != "Transpose":
            continue
        src_name = prod.input[0]
        if src_name not in inits:
            continue
        perm = None
        for a in prod.attribute:
            if a.name == "perm":
                perm = list(a.ints)
        t = inits[src_name]
        if len(t.dims) != 2 or perm not in ([1, 0], None):
            continue
        new_name = src_name + "_T"
        if new_name not in inits:
            nt = numpy_helper.from_array(
                np.ascontiguousarray(numpy_helper.to_array(t).T),
                name=new_name)
            new_inits.append(nt)
            inits[new_name] = nt
        n.input[1] = new_name
        if n.op_type == "Gemm":
            for a in n.attribute:
                if a.name == "transB":
                    a.i = 0
    m.graph.initializer.extend(new_inits)
    used = set(o.name for o in m.graph.output)
    for n in m.graph.node:
        used.update(n.input)
    nodes = [n for n in m.graph.node
             if not (n.op_type == "Transpose" and n.output[0] not in used)]
    del m.graph.node[:]
    m.graph.node.extend(nodes)
    used = set()
    for n in m.graph.node:
        used.update(n.input)
    keep = [t for t in m.graph.initializer if t.name in used]
    del m.graph.initializer[:]
    m.graph.initializer.extend(keep)
    onnx.save(m, dst, save_as_external_data=True,
              all_tensors_to_one_file=True,
              location=os.path.basename(dst) + ".data",
              size_threshold=1024)
    del m
    gc.collect()


def quantize(src_fp32, work, name):
    pt = os.path.join(work, name + "_pt.onnx")
    pretranspose(src_fp32, pt)
    q = os.path.join(work, name + "_q8.onnx")
    quantize_dynamic(pt, q, weight_type=QuantType.QInt8,
                     op_types_to_quantize=["MatMul", "Gemm"],
                     use_external_data_format=True)
    gc.collect()
    return q


def fp16cast(src_fp32, work, name):
    """fp32 initializers -> fp16 + Cast nodes (Conv-heavy models)."""
    m = onnx.load(src_fp32)
    node_outputs = set(o for n in m.graph.node for o in n.output)
    cast_nodes = []
    rename = {}
    for t in m.graph.initializer:
        if (t.data_type != TensorProto.FLOAT or t.name == ""
                or t.name in node_outputs):
            continue
        arr = numpy_helper.to_array(t)
        if arr.size < 1024:
            continue
        orig = t.name
        nt = numpy_helper.from_array(arr.astype(np.float16),
                                     name=orig + "_fp16")
        t.CopyFrom(nt)
        rename[orig] = orig + "_f32"
        cast_nodes.append(helper.make_node(
            "Cast", [orig + "_fp16"], [orig + "_f32"],
            to=TensorProto.FLOAT, name=orig + "_f32_cast"))
    for n in m.graph.node:
        for i, inp in enumerate(n.input):
            if inp in rename:
                n.input[i] = rename[inp]
    nodes = cast_nodes + list(m.graph.node)
    del m.graph.node[:]
    m.graph.node.extend(nodes)
    dst = os.path.join(work, name + "_f16c.onnx")
    onnx.save(m, dst, save_as_external_data=True,
              all_tensors_to_one_file=True,
              location=os.path.basename(dst) + ".data",
              size_threshold=1024)
    del m
    gc.collect()
    return dst


def rewrite_data_location(onnx_path, data_name):
    m = onnx.load(onnx_path, load_external_data=False)
    tensors = list(m.graph.initializer)
    for n in m.graph.node:  # Constant-node tensors can be external too
        for a in n.attribute:
            if a.HasField("t"):
                tensors.append(a.t)
    for t in tensors:
        for e in t.external_data:
            if e.key == "location":
                e.value = data_name
    with open(onnx_path, "wb") as f:
        f.write(m.SerializeToString())
    del m


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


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
    work = os.path.join(args.out, "_work")
    os.makedirs(work, exist_ok=True)
    tts = args.tts_models

    # name -> (onnx, fp16 bin or None, kind)
    specs = {
        "hubert": (os.path.join(args.hubert_dir, "chinese-hubert-base.onnx"),
                   os.path.join(args.hubert_dir,
                                "chinese-hubert-base_weights_fp16.bin"),
                   "q8"),
        "speaker": (args.speaker, None, "f16c"),
        "prompt": (os.path.join(tts, "prompt_encoder_fp32.onnx"),
                   os.path.join(tts, "prompt_encoder_fp16.bin"), "q8"),
        "t2s_first": (os.path.join(tts, "t2s_first_stage_decoder_fp32.onnx"),
                      os.path.join(tts, "t2s_shared_fp16.bin"), "q8"),
        "t2s_stage": (os.path.join(tts, "t2s_stage_decoder_fp32.onnx"),
                      os.path.join(tts, "t2s_shared_fp16.bin"), "q8"),
        "vits": (os.path.join(tts, "vits_fp32.onnx"),
                 os.path.join(tts, "vits_fp16.bin"), "f16c"),
    }
    built = {}
    for name, (onnx_path, bin16, kind) in specs.items():
        fp32 = fp32_external(onnx_path, bin16, work, name)
        built[name] = (quantize(fp32, work, name) if kind == "q8"
                       else fp16cast(fp32, work, name))
        print(name, kind, "built", flush=True)

    # t2s_encoder bin is already fp32.
    enc_bin = os.path.join(work, "t2s_enc_fp32.bin")
    shutil.copy(os.path.join(tts, "t2s_encoder_fp32.bin"), enc_bin)
    m = onnx.load(os.path.join(tts, "t2s_encoder_fp32.onnx"),
                  load_external_data=False)
    for t in m.graph.initializer:
        for e in t.external_data:
            if e.key == "location":
                e.value = "t2s_enc_fp32.bin"
    enc_fp32 = os.path.join(work, "t2s_enc_fp32.onnx")
    onnx.save(m, enc_fp32)
    del m
    built["t2s_enc"] = quantize(enc_fp32, work, "t2s_enc")
    print("t2s_enc q8 built", flush=True)

    # Stage outputs; t2s decoders share identical quantized data.
    first_data = built["t2s_first"] + ".data"
    stage_data = built["t2s_stage"] + ".data"
    assert sha256(first_data) == sha256(stage_data), \
        "t2s decoder data differ, cannot share"
    for name, path in built.items():
        out_onnx = os.path.join(args.out, os.path.basename(path))
        shutil.copy(path, out_onnx)
        if name in ("t2s_first", "t2s_stage"):
            rewrite_data_location(out_onnx, "t2s_shared_q8.data")
        else:
            shutil.copy(path + ".data",
                        os.path.join(args.out,
                                     os.path.basename(path) + ".data"))
    shutil.copy(first_data, os.path.join(args.out, "t2s_shared_q8.data"))

    # Own ORT core + JNI, SONAME/NEEDED renamed (equal length).
    for src, name in ((args.ort_core, "libonnxruntime.so"),
                      (args.ort_jni, "libonnxruntime4j_jni.so")):
        data = open(src, "rb").read()
        assert data.count(b"libonnxruntime.so") == 1, name
        data = data.replace(b"libonnxruntime.so", b"libort-ja-core.so")
        with open(os.path.join(args.out, name), "wb") as f:
            f.write(data)

    shutil.rmtree(work)
    import json
    files = []
    for name in sorted(os.listdir(args.out)):
        if name == "ja_manifest.json":
            continue
        p = os.path.join(args.out, name)
        files.append({"name": name, "size": os.path.getsize(p),
                      "sha256": sha256(p)})
    manifest = {"models": {}, "files": files}
    with open(os.path.join(args.out, "ja_manifest.json"), "w") as f:
        json.dump(manifest, f, separators=(",", ":"))

    total = 0
    for name in sorted(os.listdir(args.out)):
        p = os.path.join(args.out, name)
        size = os.path.getsize(p)
        total += size
        print(f"{name} {size} {sha256(p)}")
    print(f"TOTAL {total} bytes ({total / 1024 / 1024:.1f} MB)")


if __name__ == "__main__":
    main()
