#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
root=android/app/src/main
archive=$(mktemp)
model="$root/assets/ggml-model-htdemucs-4s-f16.bin"
trap 'rm -f "$archive" "$model.part"' EXIT
cat vendor/native-sources.tgz.part-* > "$archive"
printf '%s  %s\n' ffd34eb0669252295be5466314d4cfb6300d15d908d75ce059e27662bc5a184d "$archive" | sha256sum -c
tar -xzf "$archive" -C "$root/cpp"
patch -d "$root/cpp" -p1 < tools/demucs-normalization.patch
sha=72b17c42d308982ddb5069bc3bf48b81a5aac4cb6516e4366c0fa7cef6df0064
if ! printf '%s  %s\n' "$sha" "$model" | sha256sum -c --status 2>/dev/null; then
  mkdir -p "$root/assets"
  curl -fL --retry 3 'https://media.githubusercontent.com/media/sevagh/demucs-android/ce10ea5f1a177cdd2086e0ba13a5ab2cae0a4b44/app/src/main/assets/ggml-model-htdemucs-4s-f16.bin' -o "$model.part"
  printf '%s  %s\n' "$sha" "$model.part" | sha256sum -c
  mv "$model.part" "$model"
fi
