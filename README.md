# Ekant: offline AI chat & docs for Android

> Formerly LocalMind. App: **Ekant** (Hindi for solitude and privacy). Package: `com.banshpallabs.ekant`. Play title: "Ekant: Offline AI Chat & Docs".

Ekant runs GGUF language models (Qwen, Llama, Gemma, Phi, SmolLM, LFM2, DeepSeek R1 distills and more) entirely on an Android phone. It does not need a cloud API, an account or a server. You pick a model, the app checks it against the phone's RAM and CPU, downloads or imports it, and you chat.

It runs **llama.cpp**, the engine behind LM Studio, Ollama and Jan, compiled for Android ARM CPUs.

```
┌──────────────────── Ekant app (Java, no dependencies)     ────────────────────┐
│ Models: catalog · HF search · share-a-link · import · fit check               │
│ Chat: use-case presets · streaming · thinking view · tok/s stats              │
│ Device: CPU/RAM profile · threads · context · KV · LAN · benchmark · logs     │
└──────────────┬─────────────────────────────────────────────────────────────────┘
               │ HTTP on 127.0.0.1 (OpenAI-compatible API + llama.cpp extras)
┌──────────────▼─────────────────────────────────────────────────────────────────┐
│ llama-server child process  (lib/arm64-v8a/libllama_server.so)                │
│ + libggml-cpu-android_armv8.0 … armv9.2 (SME)  ← fastest picked at runtime     │
└────────────────────────────────────────────────────────────────────────────────┘
```

## Features

**v2.2: Google Play release**
- Package `com.banshpallabs.ekant`, targets Android 16 (API 36) with predictive back.
- AdMob ads with Google's consent form (UMP): app open, interstitial after a finished chat, rewarded "2 hours without ads", banners on Models/Settings/Guide. Never on the chat screen or while a reply is written. Debug builds use test ads.
- Read aloud fixed on Android 11+ (the text-to-speech engine must be declared in `<queries>`).
- Models screen shows recommended models first for new users; Hugging Face search above import.
- CI builds a signed Play bundle (`Ekant-play.aab`) when the upload-key secrets are set.

**v2.1: design + Play readiness**
- New design: deep gradient background, animated orb, glass cards, pill chips. Accents: Ocean / Aurora / Nebula, in light or dark.
- Voice typing (mic in the message box) and read-aloud replies, using Android's on-device speech services.
- Reply actions: copy, read aloud, regenerate, share, 👍, 👎 / report. Reported replies are hidden (Google Play AI-content policy).
- Always-on safety instructions, Play listing kit and privacy policy in `docs/`.

**v2: modern chat app**
- **Chat history** in a slide-in drawer, grouped Today / Yesterday / Previous 7 days and so on. You can search, rename, pin, share as Markdown, delete, or delete all. Chats are saved on the phone only, with atomic writes.
- **Composer:** **＋** attaches files, photos, camera shots and audio. The use-case picker sits next to it. Send becomes Stop while the model is writing.
- **Replies:** rendered Markdown, code blocks with a Copy button, collapsible "Thought for 8s" panels, Copy / Regenerate, and speed stats.
- **Message actions:** long-press your own message to copy it, or edit and resend it.
- **Model picker** in the top bar, showing what each model can read (📝 🖼 🎧).
- **Light and dark themes**, or follow the system setting.
- **Share into Ekant** from any app: PDFs, documents, photos, text, or Hugging Face links.

**File uploads: which model reads what**

| File | Models | How |
|---|---|---|
| 📕 PDF (text, password-protected too) | every model | own PDF parser: object streams, CID fonts, RC4 / AES-128 / AES-256 |
| 📄 Word, PowerPoint, Excel, OpenDocument | every model | docx / pptx (with notes) / xlsx (sheets as tables) / odt / odp / ods |
| 🧾 txt, md, csv, json, xml, yaml, log, html, 60+ code types | every model | decoded as text; code is wrapped in fences |
| 🖼 Photos, screenshots, scanned PDF pages | vision models: Qwen3-VL 2B, LFM2-VL 1.6B, SmolVLM 500M, Gemma 3 4B, Gemma 4 E2B | downscaled to 1024 px and sent to llama.cpp's `mtmd` via `--mmproj` |
| 🎧 WAV, MP3, FLAC | audio model: Ultravox 0.5 (1B) | sent as `input_audio` |

Vision and audio need the model's **adapter** (an `mmproj` GGUF). The catalog downloads it together with the model, and Hugging Face downloads offer it. The app reads the adapter's header (`clip.has_vision_encoder` / `clip.has_audio_encoder`) and the engine's `/props → modalities` to show exactly what the loaded model accepts.

**Long documents vs small context.** If a file is bigger than the model's context, Ekant asks you to choose:
- **Read in parts:** the model writes notes on each chunk, then answers from the notes. The notes are saved, so follow-up questions stay fast.
- **First part only.**

Pasted text over about 1,200 tokens becomes an attachment automatically.

**v1 features**

- **Model picker that knows your phone.** Reads total RAM, CPU clusters and ARM features (dotprod, i8mm, SVE2, SME). Every model shows a fit badge (Runs great / Should run / Tight / Too big) and the context it can afford.
- **4 ways to get models:**
  - a curated list of 14 phone-sized models, with file names checked on Hugging Face
  - Hugging Face search inside the app
  - **Share** a model page from Chrome to Ekant, which opens its GGUF files. This replaces the HF "Use this model" button, which only lists desktop apps.
  - import a `.gguf` from storage, or `adb push` it
- **Background downloads** through Android's DownloadManager: they resume and continue after you leave the app.
- **GGUF header reader.** Before loading, it shows architecture, layers, KV heads, trained context and the exact KV-cache memory per 1K tokens.
- **Use-case presets:** Quick chat, Coding, Summarize, Reasoning, Creative, Translate. Each sets context size, sampling and an editable system prompt.
- **Crash isolation.** The engine runs as a separate process. If Android kills it for memory, the app stays up and tells you why.
- **Phone as an AI server.** One toggle exposes the model on Wi-Fi: llama.cpp web chat plus an OpenAI-compatible `/v1` API, protected by an API key.
- **Benchmark and engine log** for prefill and generation tokens/s, plus llama.cpp's raw output.

## The speed problem and how Ekant handles it

**Root cause:** on a phone, reading the prompt (prefill) runs at about 20–200 tokens/s. Long instructions, chat history and pasted documents cost seconds to minutes before the first word appears, and a naive app pays that cost again on every message.

| Technique | Effect |
|---|---|
| **Prompt cache** (`cache_prompt`, one slot) | KV cache is kept between turns; each new message only prefills the new text. The ♻ count under each reply shows cached tokens. |
| **Prompt snapshots** (`/slots?action=save/restore`) | After the first reply, the processed system prompt is saved to disk. Reloading the same model + preset restores it instead of recomputing. |
| **Cache reuse + context shift** (`--cache-reuse 256 --context-shift`) | When history overflows, the cache is shifted instead of rebuilt. |
| **Quantized KV cache** (`-fa on -ctk q8_0 -ctv q8_0`) | Half the KV memory, so about 2× the context in the same RAM. Falls back to f16 automatically for models whose head size doesn't allow q8_0. |
| **Smart thinking** (`chat_template_kwargs.enable_thinking`) | Qwen3-style models skip their hidden `<think>` phase unless you pick 🧠 Reasoning. |
| **Fast cores only** | Thread count = performance cores. Efficiency cores are skipped because the slowest thread gates every token. |
| **Auto context** | The largest context (512 → preset max) that keeps weights + KV + overhead under 55% of RAM. |
| **Runtime CPU dispatch** (`GGML_BACKEND_DL` + `GGML_CPU_ALL_VARIANTS`) | One APK ships armv8.0, v8.2 dotprod, v8.6 i8mm, v9 SVE2 and v9.2 SME kernels. ggml loads the best one for the phone. |

Measured with the bundled tests against the real engine: turn 2 of a chat reused 216 cached tokens and processed only 26 new ones. A restored snapshot let a brand-new chat skip the 181-token system prompt.

## Download

**Latest APK:** https://github.com/banshpalharsh/Ekant/releases/latest/download/Ekant.apk

Open that link on your phone, install it, done. Every push to `main` rebuilds it.

## Install

The APK is built by GitHub Actions. The workflow compiles llama.cpp with the official Android NDK, then builds the app.

1. Push this repo to GitHub.
2. Open **Actions → Build APK** and wait for the run to finish (about 15–25 min the first time; later runs reuse the cached engine).
3. Download the `Ekant-apk` artifact, unzip it, and install the APK on an arm64 phone running Android 8+.

Push a tag to publish the APK as a GitHub Release:

```bash
git tag v1.0.0 && git push origin v1.0.0
```

### Stable signing (recommended)

Without secrets, CI signs with a throwaway debug key and builds no Play bundle. Each build then has a different signature, so updating forces an uninstall, which **deletes downloaded models**. Create one keystore (this is also your Google Play upload key) and add it as repo secrets:

```bash
keytool -genkeypair -v -keystore ekant.jks -alias ekant -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 ekant.jks > ekant.jks.b64
```

Under **Settings → Secrets and variables → Actions**, add: `KEYSTORE_BASE64` (the .b64 content), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (`ekant`), `KEY_PASSWORD`.

### Build locally (Android Studio / CLI)

```bash
git clone https://github.com/ggml-org/llama.cpp
git -C llama.cpp checkout 56354d960f6da37d0de1d52f3cc5254b24298423
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/<version>      # NDK r27+ recommended
./scripts/build-engine.sh llama.cpp                       # -> app/src/main/jniLibs/arm64-v8a
./gradlew assembleRelease                                 # -> app/build/outputs/apk/release/
adb install -r app/build/outputs/apk/release/app-release.apk
```

## Using it

1. **Models** tab: download a recommended model, search Hugging Face, or import a `.gguf`.
2. Tap **▶ Load**. The status pill turns green when the engine is ready.
3. **Chat** tab: pick a use case chip and start typing. **✎ Prompt** edits the system prompt; **＋ New chat** clears history but keeps the cached system prompt.

Copy a model from a PC:

```bash
adb push Qwen3-1.7B-Q4_K_M.gguf /sdcard/Android/data/com.banshpallabs.ekant/files/models/
# then Models -> Rescan
```

Use the phone as an LLM server (Device → share on local network, reload the model):

```bash
curl http://PHONE_IP:8080/v1/chat/completions \
  -H "Authorization: Bearer <key from the Device tab>" \
  -H "Content-Type: application/json" \
  -d '{"messages":[{"role":"user","content":"hello"}]}'
```

### Which model for which phone

| Phone RAM | Good choices (Q4_K_M / Q4_0) |
|---|---|
| 4 GB | Qwen3 0.6B, LFM2 1.2B, Gemma 3 1B, Llama 3.2 1B |
| 6 GB | + Qwen2.5 1.5B, Qwen2.5 Coder 1.5B, Qwen3 1.7B, SmolLM2 1.7B, Llama 3.2 3B |
| 8 GB | + Qwen3 4B Instruct 2507, Phi-4 mini, Gemma 3 4B |
| 12 GB+ | + Gemma 4 E2B and larger |

## Q&A

**Q: Why a separate process instead of JNI like most Android LLM apps?**
A: Three reasons. Out-of-memory kills and native crashes hit only the engine, not the app. llama-server already has prompt caching, slot snapshots, chat templates, context shift and an OpenAI API, so none of that is re-implemented. The same process can serve other devices on Wi-Fi.

**Q: Android blocks running downloaded binaries (W^X). How does the engine run?**
A: It isn't downloaded. `llama-server` is renamed to `libllama_server.so` and shipped in the APK. With `extractNativeLibs=true` / `useLegacyPackaging`, Android extracts it to `nativeLibraryDir`, the one app location where executing a file is allowed. `LD_LIBRARY_PATH` points to the same directory for `libllama.so`, `libggml*.so` and `libc++_shared.so`.

**Q: How does one APK run fast on both old and new phones?**
A: The engine is built with `GGML_BACKEND_DL=ON` and `GGML_CPU_ALL_VARIANTS=ON`. ggml scans the executable's directory for `libggml-cpu-*.so`, checks HWCAPs, and loads the best kernel set.

**Q: Why is the first message slow and the next ones fast?**
A: The first message pays prefill for the system prompt and your text. After that the KV cache holds them, so only new tokens are processed. After the first reply the system prompt is also saved as a snapshot for the next app start.

**Q: A model loads and then "Android killed the engine". What now?**
A: The phone ran out of RAM. In order: close other apps; set Context to 2K (Device); pick a smaller quant (Q4_0 / Q3_K_M); pick a smaller model. The fit badge is a planning estimate. Android's low-memory killer also counts other apps.

**Q: Why are Q4_0 files sometimes faster than Q4_K_M on ARM?**
A: llama.cpp repacks Q4_0 at load into layouts tuned for dotprod/i8mm (and KleidiAI on supported cores). This often gives faster prefill on ARM.

**Q: Is any data sent anywhere?**
A: Only file downloads from Hugging Face and HF search queries. Chats stay on the phone. The engine listens on `127.0.0.1` unless you enable LAN sharing, which requires an API key. The network security config allows plain HTTP only to `127.0.0.1`/`localhost`.

**Q: How are PDFs read without a library?**
A: `core/files/PdfText.java` parses the PDF itself. It handles:
- the object scan, incremental updates and compressed object streams
- Flate / LZW / ASCII85 / RunLength filters with PNG predictors
- ToUnicode CMaps for CID fonts, and WinAnsi + `/Differences` for simple fonts
- Form XObjects
- the standard security handler: RC4 40/128, AES-128, and AES-256 R5/R6 using ISO 32000-2 algorithm 2.B

The tests compare it with `pdftotext`: 99.5% word overlap on a 6,000-word LibreOffice PDF.

**Q: Scanned PDF, or a photo of a page?**
A: There is no text layer, so a text model can't read it. With a vision model loaded, the app renders the first 6 pages with Android's `PdfRenderer` and sends them as images.

**Q: GPU / NPU?**
A: CPU only. llama.cpp's Vulkan and OpenCL backends on Android are often slower than optimized ARM CPU kernels on phone GPUs, and NPU support is vendor-specific. Add them later as extra `libggml-*.so` backends.

## Project layout

```
app/src/main/java/com/banshpallabs/ekant/
  core/            pure Java, tested on the JVM
    files/         PdfText (parser + decryption), OfficeText, TextFiles, DocumentReader, Chunker
    chat/          Conversation, Attachment, ChatStore (on-disk history), ChatSession (prompt
                   building, multimodal content, context trimming, read-in-parts)
    GgufReader     streaming GGUF metadata parser (no tensor reads)
    MemoryPlanner  RAM fit, KV-cache math, auto context
    LlamaClient    SSE streaming client, prompt progress, timings, slot save/restore
    HfApi          Hugging Face search / file listing
    Catalog        curated models · Preset: use cases
  EngineManager    process lifecycle, flags, snapshot keys, failure diagnosis, LAN
  ModelStore       DownloadManager, SAF import, GGUF validation
  DeviceProfile    RAM, CPU clusters, HWCAP features, thread choice
  FileIngest       picked/shared files -> attachments (image scaling, EXIF, PdfRenderer pages)
  ui/              ChatScreen, MessageViews, ChatDrawer, Markdown, Models, Settings, Guide
                   (framework views + vector icons only, light/dark themes)
scripts/build-engine.sh   llama.cpp → arm64 engine with all CPU variants + dependency check
tests/                    JVM tests against a real host build of the same llama.cpp commit
.github/workflows/build-apk.yml
```

Run the core tests on Linux:

```bash
tests/run-core-tests.sh /path/to/llama.cpp
```

## Limits

- arm64-v8a phones only (nearly every phone since 2017).
- Split GGUFs (`-00001-of-0000N`) aren't supported yet.
- Old binary Office files (.doc/.ppt/.xls) are not read. Save them as .docx/.pptx/.xlsx.
- Image reading runs on the CPU and takes about 10–60 s per image, depending on the model and phone.
- Speed depends on the phone: expect about 5–25 tokens/s generation for 1–2B Q4 models on recent mid/high-end chips.

## Credits and licenses

- [llama.cpp / ggml](https://github.com/ggml-org/llama.cpp): MIT
- Models have their own licenses (Apache-2.0, MIT, Llama, Gemma); check each model card on Hugging Face.
