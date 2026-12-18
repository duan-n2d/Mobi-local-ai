#!/usr/bin/env bash
set -euo pipefail
DEST="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/app/src/main/cpp/llama.cpp"
REV=b8d32bd4fb5af838843a6616776b9a44dc3ac0b3
if [[ ! -d "$DEST/.git" ]]; then
  git init "$DEST"
  git -C "$DEST" remote add origin https://github.com/ggml-org/llama.cpp.git
fi
if [[ "$(git -C "$DEST" rev-parse HEAD 2>/dev/null || true)" != "$REV" ]]; then
  git -C "$DEST" fetch --depth 1 origin "$REV"
  git -C "$DEST" checkout --detach FETCH_HEAD
fi
test "$(git -C "$DEST" rev-parse HEAD)" = "$REV"
# Include upstream notices alongside the Android APK.
mkdir -p "$(dirname "$DEST")/../assets"
cp "$DEST/LICENSE" "$(dirname "$DEST")/../assets/llama.cpp-LICENSE.txt"
if [[ -d "$DEST/licenses" ]]; then
  mkdir -p "$(dirname "$DEST")/../assets/third-party-licenses"
  cp -R "$DEST/licenses/." "$(dirname "$DEST")/../assets/third-party-licenses/"
fi
