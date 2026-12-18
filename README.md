# Mobi Local AI

A private, offline-first AI runtime starting with **OnePlus Ace 5 (Snapdragon 8 Gen 3, 12 GB physical RAM + 12 GB virtual RAM)**.

**v0.1.0 · CPU-first proof of concept, no root, no cloud API key.** Termux + llama.cpp + Python standard library + SQLite.

## Installation on the phone

1. Install [Termux](https://github.com/termux/termux-app) from its official distribution. Do not mix APKs from different signing sources.
2. Open Termux. Keep the phone cool and Termux in the foreground during compilation. Allow several GB of free storage (additional space for model files).
3. Clone this public repository, then:

```bash
pkg install git
git clone https://github.com/duan-n2d/Mobi-local-ai.git
cd Mobi-local-ai
bash scripts/bootstrap-termux.sh
python -m mobi_ai doctor
python -m mobi_ai download balanced
python -m mobi_ai serve balanced
```

Open **http://127.0.0.1:8080** in the phone browser for llama.cpp's built-in chat UI. Keep the server session running; Ctrl+C stops it. The first build and download require internet, subsequent local inference does not.

This is a source build, not an APK. The runtime installer clones the official upstream default branch and records the actual commit at `~/.mobi-local-ai/runtime-revision.txt`. Set `LLAMA_REF` to an explicitly selected compatible upstream tag/commit to reproduce a build. The server flag interface may change upstream.

## Model profiles

| Profile | Model (4-bit GGUF) | Model download | Default context | Guidance |
| --- | --- | ---: | ---: | --- |
| `fast` | Qwen3 1.7B | 1.28 GB | 4096 | Quick response / RAM pressure |
| `balanced` | Qwen3 4B | 2.50 GB | 4096 | Recommended first model |
| `deep` | Qwen3 8B | 5.03 GB | 2048 | Experimental, close other apps |

These are file sizes, not total runtime RAM. Virtual RAM is swap-like storage, not a substitute for physical RAM. The launcher uses advisory MemAvailable thresholds, one inference slot, four CPU threads and no GPU offload. Downloaded files are verified by SHA-256 against the publisher's file pages.

To switch models, stop the existing server and download/start another profile:

```bash
python -m mobi_ai models
python -m mobi_ai download fast
python -m mobi_ai verify fast
python -m mobi_ai serve fast --threads 4
```

## Private chat and text knowledge

Open a second Termux session, change into the repo directory, then:

```bash
python -m mobi_ai health
python -m mobi_ai ask "Giải thích Data Mesh bằng tiếng Việt"
python -m mobi_ai chat --session work
python -m mobi_ai ingest /path/to/notes.md
python -m mobi_ai search "Airflow"
python -m mobi_ai ask "Airflow được dùng thế nào?" --rag --session work
python -m mobi_ai history --session work
python -m mobi_ai clear-history --session work
python -m mobi_ai forget-document /path/to/notes.md
```

CLI chat history is persisted locally by default; use `--no-memory` to neither read nor write it. Retrieval is simple lexical scoring over UTF-8 TXT/Markdown chunks, not embeddings or PDF/OCR. It is opt-in with `--rag`, and supplied excerpts should be treated as untrusted context. The browser UI and direct API do not automatically use this SQLite memory. Clear history and forget-document remove logical records, not guaranteed forensic erasure.

## Local API and benchmark

```bash
curl http://127.0.0.1:8080/health
curl http://127.0.0.1:8080/v1/chat/completions \
  -H 'Content-Type: application/json' \
  -d '{"model":"balanced","messages":[{"role":"user","content":"Xin chào"}],"max_tokens":128}'
python -m mobi_ai benchmark --runs 3 --max-tokens 128
```

Benchmark reports live end-to-end tokens/s and server timing when available; no fabricated device measurements. See [benchmark and Android checklist](docs/device-validation.md).

To select a different port, put the global option before the command: `python -m mobi_ai --port 8081 serve balanced`.

## Architecture

```mermaid
flowchart TD
    U[Phone owner] --> UI[Local browser UI]
    U --> CLI[Mobi AI CLI]
    CLI --> M[SQLite history and lexical retrieval]
    CLI --> API[llama-server · localhost]
    UI --> API
    API --> GGUF[One active GGUF model]
    API --> CPU[Snapdragon CPU]
```

## Security & limitations

- Server binds to loopback only; other apps on Android may still access localhost. MVP has no API authentication. Do not forward the port or expose it to Wi-Fi/the internet. Stop the server when unused.
- Data stays in Termux's private app sandbox; SQLite is not separately encrypted. Do not commit models, conversations, or credentials. Uninstalling Termux may delete its files.
- No GPU or NPU acceleration is enabled by the default build. ColorOS may terminate background services under memory or battery pressure.
- Device inference, compilation and actual thermals still need to be validated on Ace 5. Host tests mock the inference API; they do not prove mobile performance.
- Planned next: native Android UI with JNI, Vulkan/OpenCL evaluation, embeddings, voice and permission-gated agent/MCP tools.

## Development

```bash
python -m unittest discover -s tests -v
bash -n scripts/*.sh
```

Python 3.10+; no pip dependencies. Model weights are not redistributed. See [upstream Android build](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md), [server documentation](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md), and model cards: [fast](https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF), [balanced](https://huggingface.co/ggml-org/Qwen3-4B-GGUF), [deep](https://huggingface.co/Qwen/Qwen3-8B-GGUF).
