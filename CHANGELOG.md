# Changelog

## Android v0.1.0 Preview — Standalone APK source

- Native Android ARM64 UI + pinned llama.cpp JNI; no Termux dependency.
- Qwen3 1.7B/4B/8B catalog downloads, resume and SHA-256 verification, model lifecycle and local CPU chat.
- Initial APK build/sign/release workflow; hardware validation and long-term signing remain pending.

## v0.2.0 — Resource-aware Android runtime

- CPU stays default; independent experimental Vulkan build and explicit device probe.
- `plan` resolves model/profile, GPU layers, physical RAM floor and advisory battery gates; conservative `auto` selection.
- Managed foreground/background server, one instance per data directory, readiness verification and PID identity checks before graceful stop.
- Structured benchmark reports with per-run telemetry, median timing and matching-model comparison.
- Existing GGUF and SQLite data paths preserved from v0.1.
- Host tests cover launch/stop using a fake HTTP service; actual Android compilation, GPU offload and performance remain device-validation gates.

## v0.1.0 — Initial PoC

Termux CPU runtime, Qwen3 GGUF profile catalog, SHA-256 downloads, local REST API, SQLite conversation history, lexical document retrieval and baseline timing.
