# Google Play listing: Ekant

Copy-paste kit for the Play Console. Every text below is within Play's length limits.

## App name (max 30)
```
Ekant: Offline AI Chat & Docs
```
(29 characters. The launcher shows "Ekant AI".)

## Short description (max 80)
```
Private AI on your phone: chat, read PDFs & photos offline. No login, no cloud.
```

## Full description (max 4000)
```
Ekant is a private AI assistant that runs completely on your phone. After you download a model once, chat works without internet. Your messages, documents and photos never leave the device.

WHAT YOU CAN DO
• Chat with on-device AI models: Qwen, Llama, Gemma, Phi, SmolLM, LFM2, DeepSeek R1 distill and more (GGUF format)
• Chat with your files: PDF (including password-protected PDFs), Word, PowerPoint, Excel, CSV, text and code
• Summarize long documents: Ekant reads large files part by part and answers from its notes
• Ask about photos and screenshots with vision models (Qwen3-VL, LFM2-VL, SmolVLM, Gemma)
• Ask about audio files with an audio model (Ultravox)
• Use-case modes: Quick chat, Coding, Summarize, Reasoning, Creative writing, Translate
• Voice typing and read-aloud replies
• Saved chats with search, rename, pin, share and delete
• Light and dark themes with three accent colors

BUILT FOR PHONES
• Checks your phone's RAM and CPU and shows which models will run well
• Picks the fastest engine for your processor (ARMv8 to ARMv9 with SME)
• Reuses its work between messages, so follow-up replies start fast
• One-tap downloads from a curated list, Hugging Face search, or import your own .gguf file

PRIVATE BY DESIGN
• No account, no sign-in, no ads tracking, no analytics
• Chats and files are stored only inside the app on your phone
• Internet is used only to download models you choose

FOR POWER USERS
• Optional local network mode: use your phone as an AI server for your laptop (OpenAI-compatible API, protected by a key)
• Benchmark, engine log, context size, threads and memory controls

Ekant uses the open-source llama.cpp engine. Each model has its own license, shown on its download page. AI answers can be wrong; check important information.
```

Keyword notes: the title and first sentences carry the main search terms (offline AI, AI chat, private AI, PDF, documents, on-device). **Do not use** "uncensored", "unrestricted", "no filter", "jailbreak", "NSFW", or other brands' names ("ChatGPT", "Claude", "Gemini") in the title or short description. These lead to rejections under the AI-generated content, metadata and impersonation policies.

## Category, tags, rating
- Category: **Productivity**
- Tags: AI assistant, productivity, documents, office
- Content rating questionnaire: answer truthfully. The app has AI-generated text and users can type anything, so expect **Teen**. Declare "AI-generated content: yes".

## AI-generated content policy: what the app already does
- **In-app reporting:** every reply has 👎 → "Offensive or harmful" / "Not true" / "Not helpful". Offensive replies are hidden at once, the report is stored on the device (`reports.jsonl`), and the user can send it to you with one tap.
  - Set `Brand.SUPPORT_EMAIL` (app/src/main/java/dev/banshpal/localmind/Brand.java) before publishing. Otherwise reports open a GitHub issue.
- **Safety instructions:** `Brand.SAFETY_RULES` is always added before every system prompt (the user can't remove it).
- **Model list:** only mainstream instruct models from well-known publishers.

## Data safety form
- Data collected: **No**
- Data shared: **No**
- Data encrypted in transit: Yes (model downloads use HTTPS)
- Users can request deletion: Yes (Settings → Delete all chats; uninstalling removes everything)
- Note for reviewers: model files are downloaded directly from huggingface.co when the user taps Download. No personal data is sent.

## Privacy policy URL
Host `docs/privacy-policy.md` with GitHub Pages:
1. Repo → Settings → Pages → Source: "Deploy from a branch" → Branch `main`, folder `/docs` → Save.
2. After about a minute, the URL is `https://banshpalharsh.github.io/LocalMind/privacy-policy`
3. Paste that URL into Play Console → App content → Privacy policy.

## Screenshots to take (phone, 1080×2400 or similar)
1. Home screen with the orb ("How can I help you today?")
2. A reply with a code block
3. A PDF attached and summarized
4. A photo question answered by a vision model
5. The model picker sheet
6. The chat history drawer
7. Models screen showing fit badges

## Before uploading
- Build an **AAB**: `./gradlew bundleRelease` (Play needs .aab), signed with your release keystore (see README → Stable signing).
- Raise `versionCode` in app/build.gradle.kts for every upload.
- Target SDK: already 35, which Play requires.
