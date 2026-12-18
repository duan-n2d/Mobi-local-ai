#!/data/data/com.termux/files/usr/bin/bash
# Build an independent CPU or experimental Vulkan runtime. No root.
set -euo pipefail
umask 077
BACKEND="${1:-cpu}"
case "$BACKEND" in cpu|vulkan) ;; *) echo "Usage: bash scripts/bootstrap-termux.sh [cpu|vulkan]" >&2; exit 2 ;; esac
if ! command -v pkg >/dev/null; then
  echo "Run in Termux on Android, not in a normal Linux shell." >&2
  exit 1
fi
ROOT="${MOBI_AI_HOME:-$HOME/.mobi-local-ai}"
SRC="$ROOT/llama.cpp"
mkdir -p "$ROOT/models"
pkg update
pkg install -y git clang cmake make ninja python curl libandroid-spawn
BUILD="$SRC/build"
VULKAN=OFF
if [[ "$BACKEND" == vulkan ]]; then
  pkg install -y vulkan-headers vulkan-loader-android vulkan-tools glslang spirv-headers spirv-tools vulkan-extension-layer shaderc
  vulkaninfo --summary || { echo "Vulkan driver probe failed; keep the CPU runtime." >&2; exit 1; }
  BUILD="$SRC/build-vulkan"
  VULKAN=ON
fi
if [[ ! -d "$SRC/.git" ]]; then
  git clone --depth 1 https://github.com/ggml-org/llama.cpp.git "$SRC"
fi
if [[ -n "${LLAMA_REF:-}" ]]; then
  git -C "$SRC" fetch --depth 1 origin "$LLAMA_REF"
  git -C "$SRC" checkout --detach FETCH_HEAD
elif [[ "${LLAMA_UPDATE:-0}" == 1 ]]; then
  git -C "$SRC" fetch --depth 1 origin HEAD
  git -C "$SRC" checkout --detach FETCH_HEAD
fi
# Preserve the existing CPU build generator for upgrades from v0.1.
cmake -S "$SRC" -B "$BUILD" -DCMAKE_BUILD_TYPE=Release \
  -DGGML_OPENMP=OFF -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_TESTS=OFF -DLLAMA_CURL=OFF \
  -DGGML_VULKAN="$VULKAN"
cmake --build "$BUILD" --target llama-server -j "${BUILD_JOBS:-2}"
git -C "$SRC" rev-parse HEAD > "$ROOT/runtime-revision-$BACKEND.txt"
if [[ "$BACKEND" == cpu ]]; then
  cp "$ROOT/runtime-revision-cpu.txt" "$ROOT/runtime-revision.txt"
fi
"$BUILD/bin/llama-server" --version
if [[ "$BACKEND" == vulkan ]]; then
  "$BUILD/bin/llama-server" --list-devices
fi
echo "Ready: python -m mobi_ai plan balanced --backend $BACKEND"
