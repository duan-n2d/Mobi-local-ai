## Android preview v0.1.1 — Chat-first UI + local conversation memory

- A compact toolbar and a dedicated Model Settings screen give conversation and the keyboard most of the screen.
- Assistant replies render as native Markdown: headings, emphasis, lists, quotes, inline code, fenced code blocks and GFM tables. Copy preserves original Markdown. No WebView, image loading or external link opening.
- Download & load combines the model steps and returns to chat after successful load. The 1.7B model is now the default selection. Draft text is editable even before a model is loaded; sending requires an active model.
- Settings navigation does not interrupt inference or clear the existing chat. Selecting another model does not disable the currently loaded model.
- Persistent private SQLite conversation history, new chat and chat history navigation, with confirmed deletion of all saved conversations in Settings.
- Token-budgeted context combines recent conversation turns and lexical recall of relevant older turns from the same conversation. The context is still 4096 tokens (2048 on Deep); no promise of unlimited recall, cross-chat recall, or semantic embeddings.
- Existing CPU-only llama.cpp runtime, SHA-256 model verification and RAM/battery checks. Response cap increased to 512 tokens; longer replies can take more time.

**Installation:** This preview uses the distinct package `dev.duann2d.mobilocalai.chat` (launcher name **Mobi Local AI Chat**). It installs alongside v0.1.0 without removing its downloaded models. Android application-private storage is separate; download a model again in the new preview. Do not uninstall the old app just to try this release. The APK still uses a one-time preview signing certificate; persistent release signing and migration are not configured.

**Validation:** The earlier v0.1.0 was reported running on OnePlus Ace 5 with Qwen3 1.7B. This new UI must be smoke-tested on hardware, including Markdown, keyboard resizing, settings navigation and cancellation. Wide tables may be cramped on narrow phones. Mermaid, LaTeX, syntax highlighting, cross-chat memory and semantic recall are not included.
