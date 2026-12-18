# Mobi Local AI

A private, offline-first AI runtime starting with **OnePlus Ace 5 (Snapdragon 8 Gen 3, 12 GB physical RAM + 12 GB virtual RAM)**.

**v0.2.0 · CPU-first Android runtime with experimental Vulkan GPU acceleration, resource planning, managed lifecycle, and benchmark reports. No root, no cloud API key.** Termux + llama.cpp + Python standard library + SQLite.

## Standalone Android APK (preview)

An ARM64 native Android app is now available as a separate build under [android/](android/). Android v0.1.1 introduces a compact chat-first UI, Markdown previews, private persistent conversations and token-budgeted lexical memory. The v0.1.1 preview installs alongside v0.1.0; it does not overwrite its private model files.
The Android preview is built and published by the dedicated [APK release workflow](.github/workflows/android-preview.yml). Check [GitHub Releases](https://github.com/duan-n2d/Mobi-local-ai/releases) for the signed APK and SHA-256 when the build succeeds.

See [Android instructions and device checklist](android/README.md). The originally supported Termux runtime remains below.

## Installation on the phone (Termux)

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

This is a source build, not an APK. The runtime installer clones the official upstream default branch and records the actual commit per backend at `~/.mobi-local-ai/runtime-revision-cpu.txt` or `runtime-revision-vulkan.txt`. Set `LLAMA_REF` to an explicitly selected compatible upstream tag/commit for reproducibility, or `LLAMA_UPDATE=1` to refresh the upstream checkout. The server flag interface may change upstream. Stop the server before rebuilding.

## Model profiles

| Profile | Model (4-bit GGUF) | Model download | Default context | Guidance |
| --- | --- | ---: | ---: | --- |
| `fast` | Qwen3 1.7B | 1.28 GB | 4096 | Quick response / RAM pressure |
| `balanced` | Qwen3 4B | 2.50 GB | 4096 | Recommended first model |
| `deep` | Qwen3 8B | 5.03 GB | 2048 | Experimental, close other apps |

These are file sizes, not total runtime RAM. Virtual RAM is swap-like storage, not a substitute for physical RAM. The default launcher uses advisory MemAvailable thresholds, one inference slot, four CPU threads and explicitly disables GPU offload. Use the resource planner to evaluate whether a profile fits. Auto never loads the 8B profile. Downloaded files are verified by SHA-256 against the publisher's file pages.

To switch models, stop the existing server and download/start another profile:

```bash
python -m mobi_ai models
python -m mobi_ai download fast
python -m mobi_ai verify fast
python -m mobi_ai serve fast --threads 4
```

## Upgrade from v0.1

Stop the old foreground server with Ctrl+C (v0.1 did not record a managed PID). From the repository, run `git pull`. Existing downloaded models and SQLite memory remain in the same data directory. Rebuild CPU if the existing llama.cpp does not support the current flags:

```bash
LLAMA_UPDATE=1 bash scripts/bootstrap-termux.sh cpu
python -m mobi_ai --version
python -m mobi_ai plan balanced
```

## Resource manager and lifecycle

```bash
python -m mobi_ai doctor
python -m mobi_ai plan balanced --backend cpu
python -m mobi_ai plan auto --backend auto

python -m mobi_ai start balanced --backend cpu
python -m mobi_ai status
python -m mobi_ai stop
```

`plan` performs no download or inference and returns JSON with decisions, blockers and warnings. `auto` model selection chooses downloaded balanced/fast profiles using available physical RAM (not swap). It chooses fast if telemetry is unavailable. Explicit CPU remains the default; `--backend auto` opts into GPU selection if the device is detected and the RAM budget permits it.

`start` waits for a verified local health response and model alias; `serve` automatically stops its managed server on Ctrl+C. The manager keeps one instance per data directory, rejects occupied ports, and verifies process identity before stopping a recorded process. Logs and state live under `~/.mobi-local-ai/`. ColorOS can still stop detached background tasks, so use foreground `serve` if needed. A stale process record never authorizes killing an unrelated process; inaccessible process state fails closed.

A readable battery sensor triggers a conservative startup/benchmark gate at 45°C or below 15% while discharging. These readings and memory margins are advisory; they may be unavailable on Android, and they are not continuous thermal throttling or replacements for Android's own protections. `--allow-low-memory` overrides only RAM gates, not heat or battery checks.

## Experimental Vulkan acceleration

The CPU and Vulkan binaries have separate build directories. Build Vulkan only when ready to test; CPU remains available if compilation or device detection fails.

```bash
python -m mobi_ai stop
LLAMA_UPDATE=1 bash scripts/bootstrap-termux.sh vulkan
python -m mobi_ai devices
python -m mobi_ai plan balanced --backend vulkan --gpu-layers 16
python -m mobi_ai serve balanced --backend vulkan --gpu-layers 16
```

The optional Vulkan build follows the upstream [Android guide](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md) and [build documentation](https://github.com/ggml-org/llama.cpp/blob/master/docs/build.md). Termux, ColorOS driver access and recent llama.cpp compatibility are required. Use `--gpu-layers 8` for a smaller offload trial; start with fast under memory pressure. The plan reserves an extra 768 MiB of physical RAM as a heuristic for GPU use because integrated CPU/GPU share memory. It does not imply that exactly 768 MiB is allocated. No NPU acceleration, root, driver replacement, or thermal changes.

An explicit Vulkan request fails with diagnostics if no compatible device is listed. Auto selection can fall back to CPU before starting; it does not retry GPU inference or silently recover from a runtime crash.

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

Benchmark reports live end-to-end tokens/s, decode/prompt timing when available, telemetry before/after every run, medians, and managed server configuration. No fabricated device measurements. Save reports for repeatable comparisons:

```bash
python -m mobi_ai start balanced --backend cpu
python -m mobi_ai benchmark --runs 3 --max-tokens 128 --label cpu --output cpu.json
python -m mobi_ai stop
# Let the phone cool; build/probe Vulkan before starting it.
python -m mobi_ai start balanced --backend vulkan --gpu-layers 16
python -m mobi_ai benchmark --runs 3 --max-tokens 128 --label vulkan --output vulkan.json
python -m mobi_ai stop
python -m mobi_ai compare cpu.json vulkan.json
```

The comparison requires the same model alias, prompt and output token limit. Match context, threads, runtime revision and conditions when comparing; actual generated token counts may vary. Decode tokens/s is derived from llama-server timings and is null if unavailable. The total rate includes prompt processing and HTTP overhead. The reports cannot independently prove actual GPU offload; inspect logs and device utilization. See [benchmark and Android checklist](docs/device-validation.md).

To select a different port, put the global option before the command: `python -m mobi_ai --port 8081 serve balanced`.

## Architecture

```mermaid
flowchart TD
    U[Phone owner] --> UI[Local browser UI]
    U --> CLI[Mobi AI CLI]
    CLI --> M[SQLite history and lexical retrieval]
    CLI --> P[Resource planner · CPU/GPU]
    P --> S[Managed server lifecycle]
    S --> API[llama-server · localhost]
    UI --> API
    API --> GGUF[One active GGUF model]
    API --> CPU[CPU backend]
    API -. optional .-> GPU[Vulkan backend]
```

## Security & limitations

- Server binds to loopback only; other apps on Android may still access localhost. MVP has no API authentication. Do not forward the port or expose it to Wi-Fi/the internet. Stop the server when unused.
- Data stays in Termux's private app sandbox; SQLite is not separately encrypted. Do not commit models, conversations, or credentials. Uninstalling Termux may delete its files.
- CPU is enabled by default; Vulkan is experimental and unverified on Ace 5. No NPU acceleration. ColorOS may terminate background services under memory or battery pressure.
- Device inference, compilation and actual thermals still need to be validated on Ace 5. Host tests mock the inference API; they do not prove mobile performance.
- Planned next: native Android UI with JNI, on-device Vulkan/OpenCL evaluation, embeddings, voice and permission-gated agent/MCP tools.

## Development

```bash
python -m unittest discover -s tests -v
bash -n scripts/bootstrap-termux.sh && bash -n scripts/smoke.sh
```

Python 3.10+; no pip dependencies. Model weights are not redistributed. See [upstream Android build](https://github.com/ggml-org/llama.cpp/blob/master/docs/android.md), [server documentation](https://github.com/ggml-org/llama.cpp/blob/master/tools/server/README.md), and model cards: [fast](https://huggingface.co/ggml-org/Qwen3-1.7B-GGUF), [balanced](https://huggingface.co/ggml-org/Qwen3-4B-GGUF), [deep](https://huggingface.co/Qwen/Qwen3-8B-GGUF).
