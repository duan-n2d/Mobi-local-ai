# Ace 5 device validation

Target: OnePlus Ace 5, Snapdragon 8 Gen 3, 12 GB physical RAM, 12 GB extended RAM. Treat the latter as swap, not usable equivalent inference RAM.

## Acceptance checklist

- [ ] Clone and compile in Termux; record upstream commit.
- [ ] Download balanced, check SHA-256 and available disk space.
- [ ] Load model and open localhost browser UI.
- [ ] Health API responds; Vietnamese and English prompts work.
- [ ] Re-run a prompt with Wi-Fi/mobile data disabled after model is downloaded.
- [ ] Ingest synthetic Markdown and confirm retrieved text in CLI.
- [ ] Restart CLI and verify persisted history, then delete test history.
- [ ] Run benchmark with 1.7B/4B; test 8B only if sufficient available RAM.
- [ ] Close server via Ctrl+C and confirm port closes.
- [ ] Test screen-off behavior only when needed; ColorOS process policy varies.

## Measurements

For each profile record firmware, runtime commit, battery level, ambient conditions, physical MemAvailable before/after, profile, thread count, context size, prompt, completion tokens, wall time, server timing, and any thermal throttling.

Start at four threads. Compare 2/4/6 using the same prompt and generation limit; repeat with a short cooldown. Avoid heavy continuous runs, stop if the device gets uncomfortably hot, and do not disable thermal protection. For an 8B trial, use a short context, close other apps, and stop if memory pressure or stability issues appear.

```bash
python -m mobi_ai doctor
python -m mobi_ai serve balanced --threads 4
# In a separate session:
python -m mobi_ai benchmark --runs 3 --max-tokens 128
```

End-to-end completion tokens/s includes local HTTP overhead and prompt processing; server-reported timings may distinguish processing and decoding. They are not interchangeable. No on-phone benchmark results are included yet.

## Roadmap gates

1. **CPU baseline:** reliable model load, offline chat, benchmark, no root.
2. **Mobile UI:** native Kotlin + JNI; foreground-task lifecycle and explicit stop controls.
3. **Backend comparison:** a compatible llama.cpp Vulkan/OpenCL build, power and thermals measured against CPU. No automatic GPU or NPU performance assumptions.
4. **Personal knowledge:** local multilingual embedding model, bounded vector index, encryption/export/delete controls; PDF extraction and OCR.
5. **Agent tools:** allowlisted Android intents, confirmations for side effects, MCP adapters with explicit permissions.
