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

- Activity UI with model selection, download/verify, load/unload, chat, cancellation.
- Application-private model files; no account, cloud inference or cleartext HTTP.
- Native JNI calls serialized by a single executor; atomic cancellation and CPU-only llama.cpp model/context.
- Qwen3-specific non-thinking ChatML prompt formatting, limited recent in-session history and max 256 generated tokens.
- RAM and battery preflight gates; these are advisory, not continuous thermal control.
- No Termux or Python runtime required.

## Device validation

1. Install APK on OnePlus Ace 5. Open it and download Fast using Wi-Fi.
2. Confirm model verification, choose Load, send "Xin chào" and confirm text response.
3. Disable Wi-Fi/mobile data and send a second prompt. Confirm local response.
4. Try cancellation during prompt generation; unload and confirm RAM recovery.
5. Repeat with Balanced only if available RAM permits. Try Deep only after stable benchmarks.
6. Record Android/ColorOS version, load time, response latency, peak temperature, and any crashes.

GPU/NPU, general model imports, OCR/vector search and persistent conversation history are not implemented in this preview. Source/build tests are not a substitute for validating the installed APK on hardware.
