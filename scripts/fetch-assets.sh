#!/usr/bin/env bash
# Download the ZipVoice model, vocoder and sherpa-onnx AAR (not in git).
set -euo pipefail
cd "$(dirname "$0")/.."
MODEL_DIR=app/src/main/assets/model
FULL_MODEL_DIR=app/src/full/assets/model
mkdir -p "$MODEL_DIR" "$FULL_MODEL_DIR" app/libs /tmp/bodle-voice-dl
cd /tmp/bodle-voice-dl
curl -L --fail -o model.tar.bz2 https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia.tar.bz2
tar xf model.tar.bz2
curl -L --fail -o vocoder.onnx https://github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models/vocos_24khz.onnx
curl -L --fail -o sherpa-onnx-2.0.4.aar https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar
curl -L --fail -o jump3r-1.0.5.jar https://repo1.maven.org/maven2/de/sciss/jump3r/1.0.5/jump3r-1.0.5.jar
curl -L --fail -o onnxruntime-android-1.28.0.aar https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.28.0/onnxruntime-android-1.28.0.aar
curl -L --fail -o cmudict.dict https://raw.githubusercontent.com/cmusphinx/cmudict/master/cmudict.dict
cd - > /dev/null
# Model .onnx files go to the full flavor only; lite downloads them
# on first use. tokens/lexicon stay in main (both packages).
cp /tmp/bodle-voice-dl/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia/encoder.int8.onnx \
   /tmp/bodle-voice-dl/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia/decoder.int8.onnx \
   "$FULL_MODEL_DIR/"
cp /tmp/bodle-voice-dl/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia/tokens.txt \
   /tmp/bodle-voice-dl/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia/lexicon.txt \
   "$MODEL_DIR/"
cp /tmp/bodle-voice-dl/vocoder.onnx "$FULL_MODEL_DIR/"
cp /tmp/bodle-voice-dl/sherpa-onnx-2.0.4.aar app/libs/
# Mini package: patched AAR with loadLibrary() calls neutralized;
# the app downloads the .so files once and loads them by path.
python3 scripts/patch-sherpa-aar.py app/libs/sherpa-onnx-2.0.4.aar \
  app/libs/sherpa-onnx-2.0.4-noload.aar
cp /tmp/bodle-voice-dl/jump3r-1.0.5.jar app/libs/
# ORT Java API for GPT-SoVITS Japanese clone: patched AAR, no .so
# ships in any APK (JNI lib downloads with the ja-model pack).
python3 scripts/patch-sherpa-aar.py /tmp/bodle-voice-dl/onnxruntime-android-1.28.0.aar \
  app/libs/onnxruntime-android-1.28.0-noload.aar
# strip-ort: remove ORT native libs from the AAR entirely; core
# libonnxruntime.so comes from sherpa, JNI lib downloads with
# the ja-model pack. Keeps mini/lite APK sizes unchanged.
python3 - <<'PYEOF'
import zipfile, os
p = "app/libs/onnxruntime-android-1.28.0-noload.aar"
zin = zipfile.ZipFile(p)
with zipfile.ZipFile(p + ".tmp", "w", zipfile.ZIP_DEFLATED) as z:
    for i in zin.infolist():
        if not i.filename.startswith("jni/"):
            z.writestr(i, zin.read(i.filename))
zin.close(); os.replace(p + ".tmp", p)
PYEOF
# English synthesis needs English word->IPA entries in the lexicon
# (shipped lexicon is Chinese-only; sherpa-onnx >=2.0 ignores the
# espeak-ng data dir). Generated from CMUdict, ~126k words.
python3 scripts/make-en-lexicon.py /tmp/bodle-voice-dl/cmudict.dict "$MODEL_DIR/lexicon.txt"
# Japanese synthesis: kana->IPA entries (romaji syllables read as
# English words and garble). App feeds space-separated kana.
python3 scripts/make-ja-lexicon.py "$MODEL_DIR/lexicon.txt"
# Built-in voices removed in v1.3.11: no reference WAVs to decode.

# Fail loudly if the lexicon lost its English/kana entries: a
# Chinese-only lexicon builds fine but silently breaks en/ja.
grep -q '^hello ' "$MODEL_DIR/lexicon.txt" || { echo "lexicon missing English entries" >&2; exit 1; }
grep -q '^あ ' "$MODEL_DIR/lexicon.txt" || { echo "lexicon missing kana entries" >&2; exit 1; }

echo "assets ready"
