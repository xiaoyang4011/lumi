#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build
test -x build/venv/bin/python || python3.11 -m venv build/venv
build/venv/bin/python -m pip install --only-binary=:all: -r mac/requirements.txt
model=sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17
archive=build/recognition.tar.bz2
if [[ ! -f "$archive" ]]; then
    curl -L --fail --retry 2 -o "$archive" "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$model.tar.bz2"
fi
echo "7d1efa2138a65b0b488df37f8b89e3d91a60676e416f515b952358d83dfd347e  $archive" | shasum -a 256 -c -
tar -xjf "$archive" -C build "$model/model.int8.onnx" "$model/tokens.txt" "$model/LICENSE"
