#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
native=app/src/main/cpp
temp="$(mktemp -d)"
trap 'rm -rf "$temp"' EXIT
for src in "$native"/demucs/*.cpp tools/native_smoke.cpp; do
  ( g++ -std=c++17 -O2 -DNDEBUG -I"$native" -I"$native/eigen" -I"$native/demucs" -c "$src" -o "$temp/$(basename "$src").o" ) &
  if [[ "$(jobs -rp | wc -l)" -ge 3 ]]; then wait -n; fi
done
wait
g++ "$temp"/*.o -o "$temp/smoke"
"$temp/smoke" "$native/../assets/ggml-model-htdemucs-4s-f16.bin"
