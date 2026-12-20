#!/usr/bin/env bash
# Build + publish the ja-model-v1 release pack in CI.
# See scripts/ja-model-workflow.md for the workflow wrapper.
# Idempotent: exits 0 without rebuilding if the release exists
# (set FORCE_JA_MODEL=1 to rebuild and clobber assets).
# Requires: gh (GH_TOKEN), python3.10+, curl, unzip.
set -euo pipefail

REPO="${GITHUB_REPOSITORY:-510790312-qq/bodle-voice}"
TAG="ja-model-v1"
WORK="${JA_MODEL_WORK:-/tmp/ja-model-ci}"
STAGING="$WORK/staging"
mkdir -p "$WORK" "$STAGING"

if [ "${FORCE_JA_MODEL:-0}" != "1" ] &&
   gh release view "$TAG" --repo "$REPO" >/dev/null 2>&1; then
  echo "$TAG release already exists, skipping (FORCE_JA_MODEL=1 to rebuild)"
  exit 0
fi

python3 -m pip install --quiet --upgrade pip
# Genie-TTS converter (pinned; pulls torch CPU + onnx etc.)
python3 -m pip install --quiet "genie-tts==2.0.2" onnx numpy huggingface_hub

# Official GPT-SoVITS base weights (MIT). Conversion loads pickle
# weights: official release only, in CI, never on device.
python3 - <<'PY'
from huggingface_hub import hf_hub_download, snapshot_download
import os
work = os.environ.get("JA_MODEL_WORK", "/tmp/ja-model-ci")
base = os.path.join(work, "base"); os.makedirs(base, exist_ok=True)
hf_hub_download("lj1995/GPT-SoVITS", "s1v3.ckpt", local_dir=base)
hf_hub_download("lj1995/GPT-SoVITS", "v2Pro/s2Gv2ProPlus.pth",
                local_dir=base)
# GenieData: chinese-hubert-base + speaker_encoder.onnx only.
snapshot_download(
    "High-Logic/Genie", repo_type="model",
    allow_patterns=[
        "GenieData/chinese-hubert-base/*",
        "GenieData/speaker_encoder.onnx",
    ],
    local_dir=work)
PY

# Genie-TTS checks GENIE_DATA_DIR (default ./GenieData) at import time
# and interactively prompts to download if missing -> EOFError in CI.
# Point it at the pre-downloaded copy above so import never prompts.
export GENIE_DATA_DIR="$WORK/GenieData"
test -d "$GENIE_DATA_DIR/chinese-hubert-base"
test -f "$GENIE_DATA_DIR/speaker_encoder.onnx"

# Convert base weights to ONNX (Genie layout, fp16 bins).
python3 - <<'PY'
import os, genie_tts as genie
work = os.environ.get("JA_MODEL_WORK", "/tmp/ja-model-ci")
genie.convert_to_onnx(
    torch_pth_path=os.path.join(work, "base/v2Pro/s2Gv2ProPlus.pth"),
    torch_ckpt_path=os.path.join(work, "base/s1v3.ckpt"),
    output_dir=os.path.join(work, "tts_models"),
)
PY

# ORT JNI lib (arm64) from onnxruntime-android AAR on Maven.
curl -L --fail -o "$WORK/onnxruntime-android.aar" \
  https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.28.0/onnxruntime-android-1.28.0.aar
unzip -o -j "$WORK/onnxruntime-android.aar" \
  'jni/arm64-v8a/libonnxruntime4j_jni.so' -d "$WORK"

# Assemble pack + ja_manifest.json (models map + files hashes).
python3 scripts/make-ja-model.py \
  --tts-models "$WORK/tts_models" \
  --hubert-dir "$WORK/GenieData/chinese-hubert-base" \
  --speaker "$WORK/GenieData/speaker_encoder.onnx" \
  --ort-jni "$WORK/libonnxruntime4j_jni.so" \
  --out "$STAGING"

ls -lh "$STAGING"
# Publish: create if missing, else clobber-upload (FORCE path).
if gh release view "$TAG" --repo "$REPO" >/dev/null 2>&1; then
  gh release upload "$TAG" "$STAGING"/* --repo "$REPO" --clobber
else
  gh release create "$TAG" "$STAGING"/* --repo "$REPO" \
    --latest=false \
    --title "X配音 日语克隆模型 ja-model-v1" \
    --notes "GPT-SoVITS v2ProPlus 日语克隆模型包，App 首次日语生成时自动下载。ja_manifest.json 为文件清单与校验。"
fi
echo "ja-model-v1 published"
