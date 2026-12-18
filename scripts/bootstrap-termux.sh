#!/data/data/com.termux/files/usr/bin/bash
# Install packages and compile llama.cpp from official upstream. No root.
set -euo pipefail
umask 077
if ! command -v pkg >/dev/null; then
  echo "Run in Termux on Android, not in a normal Linux shell." >&2
  exit 1
fi
ROOT="${MOBI_AI_HOME:-$HOME/.mobi-local-ai}"
SRC="$ROOT/llama.cpp"
mkdir -p "$ROOT/models"
pkg update
pkg install -y git clang cmake make python curl libandroid-spawn
if [[ ! -d "$SRC/.git" ]]; then
  git clone --depth 1 https://github.com/ggml-org/llama.cpp.git "$SRC"
fi
if [[ -n "${LLAMA_REF:-}" ]]; then
  git -C "$SRC" fetch --depth 1 origin "$LLAMA_REF"
  git -C "$SRC" checkout --detach FETCH_HEAD
fi
cmake -S "$SRC" -B "$SRC/build" -DCMAKE_BUILD_TYPE=Release \
  -DGGML_OPENMP=OFF -DLLAMA_BUILD_SERVER=ON -DLLAMA_BUILD_TESTS=OFF -DLLAMA_CURL=OFF
cmake --build "$SRC/build" --target llama-server -j "${BUILD_JOBS:-2}"
git -C "$SRC" rev-parse HEAD > "$ROOT/runtime-revision.txt"
"$SRC/build/bin/llama-server" --version
echo "Ready. Next: python -m mobi_ai download balanced"
