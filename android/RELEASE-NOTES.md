## Android preview v0.1.0

Native on-device AI for Android ARM64, initially targeting OnePlus Ace 5 (12 GB physical RAM).

- No Termux, root, account, local server, or cloud API key.
- Download Qwen3 1.7B / 4B / 8B Q4_K_M catalog models from Hugging Face; resume and verify SHA-256.
- CPU-only native inference through a pinned llama.cpp JNI library.
- Model load/unload, RAM/battery checks, cancellation and session chat.

Install the APK on an Android 9+ ARM64 phone. Use Wi-Fi for the initial model download and start with **Fast (1.7B)** for the first smoke test, then Balanced (4B).

The APK is non-debuggable and signed with a one-time preview certificate. Its SHA-256 is provided. A future APK signed with a different certificate cannot upgrade this install in place; uninstalling deletes app-private downloaded models and chat data. Stable release signing is not configured yet.

**Preview, not a device-certified release.** Actual Ace 5 load, latency, battery, thermals, and offline operation need to be validated. GPU/NPU acceleration, persistent chat history, external GGUF import, vector RAG, and voice are not included in this APK. Termux CLI v0.2.0 remains available in the repository.
