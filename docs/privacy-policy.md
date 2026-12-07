# Privacy Policy: Ekant (Offline AI Chat & Docs)

_Last updated: 7 December 2026_

Ekant is an AI assistant that runs on your phone. This policy explains what happens to your data.

## Summary
- **We do not collect, store or share any personal data.**
- There is no account, sign-in, analytics or advertising SDK.
- Your chats, files, photos and audio stay on your device.

## What stays on your device
- **Chats** and the files you attach are saved inside the app's private storage. You can delete one chat, or all chats in Settings → Chats. Uninstalling the app deletes everything.
- **Attachments** (PDFs, documents, images, audio) are processed on the device. Text is extracted locally, and images and audio are read by the AI model on the device.
- **Reports** you make on AI responses are saved in the app's storage. They leave the phone only if you choose "Send to developer", which opens your own e-mail app (or a GitHub issue page) so you can review the message before sending.

## Internet use
The app connects to the internet only when you ask it to:
- **Model downloads** from Hugging Face (huggingface.co) when you tap Download or search for models. Hugging Face receives a normal web request (your IP address and the file requested), under [Hugging Face's privacy policy](https://huggingface.co/privacy). If you add a Hugging Face token for gated models, it is stored only on your phone and sent only to huggingface.co.
- **Local network mode** (off by default): if you turn it on, devices on the same Wi-Fi that have the API key you see in the app can use the AI model on your phone.

Voice typing and read-aloud use your phone's built-in speech services, which are covered by their providers' privacy policies (for example, Google's).

## Permissions
- **Internet:** downloading models and the optional local network mode.
- **Camera:** not requested. When you take a photo, Android's own camera app is used and the photo is handed to Ekant.
- **Files:** only files you pick yourself through Android's file picker.

## Children
The app is not directed to children under 13.

## Contact
Questions: open an issue at https://github.com/banshpalharsh/LocalMind/issues
