#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
archive="$(mktemp)"
trap 'rm -f "$archive"' EXIT
cat vendor/native-sources.tgz.part-* > "$archive"
printf '%s  %s\n' ffd34eb0669252295be5466314d4cfb6300d15d908d75ce059e27662bc5a184d "$archive" | sha256sum -c
tar -xzf "$archive" -C app/src/main/cpp
patch -d app/src/main/cpp -p1 < tools/demucs-normalization.patch
