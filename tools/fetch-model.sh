#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
model=app/src/main/assets/ggml-model-htdemucs-4s-f16.bin
sha=72b17c42d308982ddb5069bc3bf48b81a5aac4cb6516e4366c0fa7cef6df0064
if printf '%s  %s\n' "$sha" "$model" | sha256sum -c --status 2>/dev/null; then exit 0; fi
mkdir -p "$(dirname "$model")"
trap 'rm -f "$model.part"' EXIT
curl -fL --retry 3 'https://media.githubusercontent.com/media/sevagh/demucs-android/ce10ea5f1a177cdd2086e0ba13a5ab2cae0a4b44/app/src/main/assets/ggml-model-htdemucs-4s-f16.bin' -o "$model.part"
printf '%s  %s\n' "$sha" "$model.part" | sha256sum -c
mv "$model.part" "$model"
