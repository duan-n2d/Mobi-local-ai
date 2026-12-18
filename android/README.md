# Mobi Local AI Android preview

The standalone Android app is independent of the Termux CLI. Installation does not install model weights; download one model using the app.

## Build

Prerequisites: JDK 17, Gradle 8.9, Android SDK 35, NDK 28.2.13676358 and CMake 3.22.1.

```bash
bash android/fetch-native.sh
cd android
gradle :app:assembleRelease
```

The CMake build embeds a pinned upstream llama.cpp commit in an ARM64 shared JNI library. Upstream code is fetched at build time; its license is packaged in APK assets. The unsigned output requires signing before installation; the GitHub Actions workflow aligns, signs and verifies the preview APK and publishes it as a GitHub prerelease.

## Architecture

- Chat-first Activity UI with dedicated model Settings, download & load, unload, cancellation and native Markdown response previews (Markwon core and tables).
- Application-private model files; no account, cloud inference or cleartext HTTP.
- Native JNI calls serialized by a single executor; atomic cancellation and CPU-only llama.cpp model/context.
- Qwen3-specific non-thinking ChatML; private SQLite conversation history, recent turns and lexical recall (same conversation), exact token counting with llama.cpp and max 512 generated tokens.
- RAM and battery preflight gates; these are advisory, not continuous thermal control.
- No Termux or Python runtime required.

## Device validation

1. Install the v0.1.1 APK on OnePlus Ace 5. The separate launcher name is Mobi Local AI Chat; v0.1.0 and its private model files remain untouched. Open Settings and download & load Fast using Wi-Fi.
2. Confirm model verification and automatic load, then send "Xin chào" and confirm text response. Ask for a Markdown list, heading, code block and table; check that Copy preserves the original source. Open/close Settings with the keyboard open and confirm the transcript and draft survive.
3. Disable Wi-Fi/mobile data and send a second prompt. Confirm local response. Tell the assistant a project name, then ask follow-ups; close/reopen the app and load the model, resume the saved chat, and ask for that name. Create a new chat and verify context is isolated. Check that clear history requires confirmation and leaves model files intact.
4. Try cancellation during prompt generation; unload and confirm RAM recovery.
5. Repeat with Balanced only if available RAM permits. Try Deep only after stable benchmarks.
6. Record Android/ColorOS version, load time, response latency, peak temperature, and any crashes.

GPU/NPU, general model imports, OCR/vector search and semantic/cross-chat recall are not implemented in this preview. Source/build tests are not a substitute for validating the installed APK on hardware.
