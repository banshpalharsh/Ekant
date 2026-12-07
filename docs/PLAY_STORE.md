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
• No account, no sign-in, no analytics
• Free with ads, never inside a chat. Watch one short video to turn ads off for 2 hours
• Chats and files are stored only inside the app on your phone and are never shared with advertisers
• Internet is used to download the models you choose and to show ads

FOR POWER USERS
• Optional local network mode: use your phone as an AI server for your laptop (OpenAI-compatible API, protected by a key)
• Benchmark, engine log, context size, threads and memory controls

Ekant uses the open-source llama.cpp engine. Each model has its own license, shown on its download page. AI answers can be wrong; check important information.
```

Keyword notes: the title and first sentences carry the main search terms (offline AI, AI chat, private AI, PDF, documents, on-device). **Do not use** "uncensored", "unrestricted", "no filter", "jailbreak", "NSFW", or other brands' names ("ChatGPT", "Claude", "Gemini") in the title or short description. These lead to rejections under the AI-generated content, metadata and impersonation policies.

## Category, tags, rating
- Category: **Productivity**
- Tags: AI assistant, productivity, documents, office
- **Contains ads: Yes** (Play Console → App content → Ads).
- Content rating questionnaire: answer truthfully. Users type anything and the app shows AI-generated text, so expect **Teen**. Declare "AI-generated content: yes".
- Target audience: **18+** (or 13+). Do not select any age group under 13: the app is not designed for children, and ads would then fall under the Families policy.

## AI-generated content policy: what the app already does
- **In-app reporting:** every reply has 👎 → "Offensive or harmful" / "Not true" / "Not helpful". Offensive replies are hidden at once, the report is stored on the device (`reports.jsonl`), and the user can e-mail it to contact@banshpallabs.com with one tap.
- **Safety instructions:** `Brand.SAFETY_RULES` is always added before every system prompt (the user can't remove it).
- **Model list:** only mainstream instruct models from well-known publishers.

## Ads: what the app does (AdMob policy)
| Ad unit | Where | Rules in code (`Ads.java`) |
|---|---|---|
| App open `…/9082848638` | Coming back to Ekant after 30 s+; cold start only if ready within 4 s and the screen was not touched | Never on the first launch, never over a consent form, never while a reply is written, ≥60 s after any other full-screen ad |
| Interstitial `…/7769766962` | After a finished chat, when the user taps New chat | ≥3 min apart, never while a reply is written |
| Rewarded `…/9286862768` | Settings → Ads & privacy → "Watch a video" | Optional; grants 2 hours without any ads |
| Banner `…/5054818769` | Bottom of Models, Settings, Guide | Never on the chat screen |

- Consent: Google UMP form for EEA/UK/CH users before any ad request; "Privacy choices" in Settings when required. **Create the GDPR message in AdMob → Privacy & messaging → European regulations → Create message → select the Ekant app → Publish**, or EEA users see no form and get non-personalised/limited ads.
- Debug builds use Google test ads; only release builds (the APK/AAB from GitHub Releases) use the real IDs. Never tap your own live ads: add your phone as a test device in AdMob → Settings → Test devices.
- `app-ads.txt` is already live on the developer website (banshpallabs.com/app-ads.txt). In Play Console → Store settings, the **Website** field must be exactly `https://banshpallabs.com` so AdMob can find it. Then in AdMob → Apps → Ekant → link the app to its Play listing once it is published.

## Data safety form (with ads)
Answer in Play Console → App content → Data safety:
- Does your app collect or share any of the required user data types? **Yes**
- Is all data encrypted in transit? **Yes**
- Can users request data deletion? **Yes** (contact@banshpallabs.com; chats are deleted in Settings → Chats or by uninstalling)
- Data types (all **Collected** and **Shared**, processed **ephemerally: No**, **required** — users can't turn ads off permanently; purposes **Advertising or marketing**, **Analytics**, **Fraud prevention, security, and compliance**):
  - Device or other IDs (Advertising ID)
  - App activity → App interactions
  - App info and performance → Crash logs, Diagnostics
  - Location → Approximate location (from IP address)
- Not collected: messages, files and documents, photos, audio, contacts, personal info. Chats never leave the phone.
- Play Console → App content → **Advertising ID**: "Yes, my app uses advertising ID" → purpose **Advertising or marketing**.

## Privacy policy URL
`https://banshpallabs.com/privacy/ekant/` (linked in the app: Settings → Ads & privacy → Privacy policy).
Publish it once: copy `docs/site/privacy/ekant/index.html` from this repo to `privacy/ekant/index.html` in your website repo (banshpalharsh.github.io), commit, and open the URL to check it loads.

## Screenshots to take (phone, 1080×2400 or similar)
`ui-screenshots.zip` on each GitHub Release has the main screens from an emulator (with test ads). For the listing, take real-phone screenshots without ads:
1. Home screen with the orb ("How can I help you today?")
2. A reply with a code block
3. A PDF attached and summarized
4. A photo question answered by a vision model
5. The model picker sheet
6. The chat history drawer
7. Models screen showing fit badges

## Before uploading
- Upload **Ekant-play.aab** from the GitHub Release. It is only built when the `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` secrets are set (README → Stable signing). That key becomes your Play **upload key**: keep the .jks file and passwords safe.
- `versionCode` rises automatically with every CI run (1000 + run number), so every upload is accepted.
- Target SDK 36 (Android 16), as Play requires for new apps since 31 Aug 2026. Native libraries are 16 KB page aligned.
- Package name: `com.banshpallabs.ekant` (permanent after the first upload).
- New personal developer accounts must run a closed test (12 testers, 14 days) before production; organization accounts skip this.
