#!/usr/bin/env bash
# Download the ZipVoice model, vocoder and sherpa-onnx AAR (not in git).
set -euo pipefail
cd "$(dirname "$0")/.."
MODEL_DIR=app/src/main/assets/model
mkdir -p "$MODEL_DIR" app/libs /tmp/bodle-voice-dl
cd /tmp/bodle-voice-dl
curl -L --fail -o model.tar.bz2 https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia.tar.bz2
tar xf model.tar.bz2
curl -L --fail -o vocoder.onnx https://github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models/vocos_24khz.onnx
curl -L --fail -o sherpa-onnx-2.0.4.aar https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar
curl -L --fail -o jump3r-1.0.5.jar https://repo1.maven.org/maven2/de/sciss/jump3r/1.0.5/jump3r-1.0.5.jar
cd - > /dev/null
cp /tmp/bodle-voice-dl/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia/encoder.int8.onnx \
   /tmp/bodle-voice-dl/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia/decoder.int8.onnx \
   /tmp/bodle-voice-dl/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia/tokens.txt \
   /tmp/bodle-voice-dl/sherpa-onnx-zipvoice-distill-int8-zh-en-emilia/lexicon.txt \
   "$MODEL_DIR/"
cp /tmp/bodle-voice-dl/vocoder.onnx "$MODEL_DIR/"
cp /tmp/bodle-voice-dl/sherpa-onnx-2.0.4.aar app/libs/
cp /tmp/bodle-voice-dl/jump3r-1.0.5.jar app/libs/
# reference.wav is stored base64-encoded in git (binary); decode it if missing
for ref in reference reference-goutou reference-menghuhu reference-danta reference-xiaoqi reference-zuozuo reference-chizi reference-nazi reference-kunle; do
  if [ ! -f "$MODEL_DIR/$ref.wav" ] && [ -f "$MODEL_DIR/$ref.wav.b64" ]; then
    base64 -d "$MODEL_DIR/$ref.wav.b64" > "$MODEL_DIR/$ref.wav"
  fi
done

# Offline ASR (Paraformer zh small int8) for reference transcripts
if [ ! -f "$MODEL_DIR/asr-paraformer.int8.onnx" ]; then
  curl -L --fail -o "$MODEL_DIR/asr-paraformer.int8.onnx" \
    "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/model.int8.onnx"
fi
if [ ! -f "$MODEL_DIR/asr-tokens.txt" ]; then
  curl -L --fail -o "$MODEL_DIR/asr-tokens.txt" \
    "https://huggingface.co/csukuangfj/sherpa-onnx-paraformer-zh-small-2024-03-09/resolve/main/tokens.txt"
fi

echo "assets ready"
