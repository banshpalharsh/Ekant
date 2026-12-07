package dev.banshpal.localmind.ui;

import android.graphics.Typeface;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import dev.banshpal.localmind.MainActivity;

public final class GuideScreen extends Screen {
    public GuideScreen(MainActivity a) {
        super(a);
    }

    @Override
    protected View build() {
        LinearLayout col = Ui.vbox(a);
        col.addView(Ui.appBar(a, "Guide", a::showChat));
        ScrollView sv = new ScrollView(a);
        LinearLayout root = Ui.vbox(a);
        root.setPadding(dp(14), 0, dp(14), dp(28));
        sv.addView(root);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));

        filesSection(root);

        section(root, "How LocalMind works",
                "LocalMind bundles llama.cpp (the engine behind LM Studio, Ollama and Jan) compiled for Android ARM CPUs. "
                        + "When you load a model, the engine starts as a separate process on the phone and the app talks to it over 127.0.0.1. "
                        + "If a model is too big, Android kills only the engine, not the app.\n\n"
                        + "At start the engine checks the CPU and picks the fastest kernel it supports: ARMv8.0, v8.2 dotprod, v8.6 i8mm, or v9 SVE2/SME.", null);

        section(root, "1 · Pick a model that fits",
                "Models are GGUF files. File size is roughly the RAM they need, plus a little for the context.\n\n"
                        + "• 4 GB RAM phone: 0.5B–1B models (Qwen3 0.6B, Gemma 3 1B, Llama 3.2 1B)\n"
                        + "• 6 GB: up to 1.5B–3B (Qwen2.5 1.5B, Qwen3 1.7B, Llama 3.2 3B)\n"
                        + "• 8 GB+: 3B–4B (Qwen3 4B, Phi-4 mini, Gemma 3 4B)\n"
                        + "• 12 GB+: Gemma 4 E2B and other larger models\n\n"
                        + "Every model card shows a fit badge for this phone. Prefer Q4_K_M or Q4_0. Q4_0 is often the fastest on ARM because llama.cpp repacks it for i8mm/dotprod at load.", null);

        section(root, "2 · Get the model onto the phone",
                "Three ways, all in the Models tab:\n\n"
                        + "• Recommended list: one tap, downloaded by Android's download manager, so it continues in the background.\n"
                        + "• Search Hugging Face: type a name (e.g. \"qwen3 gguf\"), open a repo, pick a file. Gated repos need your HF token (Device tab).\n"
                        + "• Import: pick a .gguf you already have (Downloads, SD card, USB drive), or push it from a PC:",
                "adb push model.gguf /sdcard/Android/data/dev.banshpal.localmind/files/models/");

        section(root, "3 · Load and chat",
                "Tap the model name at the top of the chat and pick a model (or Load in Models). The first load takes a few seconds.\n\n"
                        + "Next to ＋ in the message box is the use case: ⚡ Quick chat 2K · 💻 Coding 4K · 📄 Summarize 8K · 🧠 Reasoning 4K · ✍️ Creative 4K · 🌐 Translate 2K. "
                        + "Each sets context size, temperature and instructions; \"Edit instructions\" changes them.\n\n"
                        + "☰ (top left) opens your saved chats: search, rename, pin, share or delete them. ✎ (top right) starts a new chat. "
                        + "Long-press your own message to copy or edit it; under each reply are Copy, Regenerate and speed stats.", null);

        section(root, "Why long prompts no longer slow you down",
                "A phone reads a prompt (prefill) at roughly 20–200 tokens/s, so a 1,500-token instruction block can take 10–60 s. LocalMind avoids paying that more than once:\n\n"
                        + "• Prompt cache: the engine keeps processed tokens in its KV cache. Each new message only processes the new text. The ♻ number under a reply shows how many tokens came from the cache.\n"
                        + "• Prompt snapshots: after the first reply, the processed system prompt is saved to disk. Next time you load the same model and use case, it is restored in a fraction of a second instead of recomputed.\n"
                        + "• Cache reuse: when old messages scroll out of the context, the engine shifts the cache instead of starting over.\n"
                        + "• Compressed KV cache (q8_0 + flash attention): half the memory per token, so twice the context in the same RAM.\n"
                        + "• Smart thinking: Qwen3-style models skip their hidden <think> phase unless you pick 🧠 Reasoning, which saves hundreds of tokens per answer.\n"
                        + "• Fast cores only: efficiency cores are left out, because one slow core holds back every token.", null);

        section(root, "Phone as an AI server",
                "Device → turn on \"Share the model on the local network\" and reload. Any laptop on the same Wi-Fi can then open the llama.cpp web chat at the shown URL, or use the OpenAI-compatible API with the API key. Example with the OpenAI Python SDK:",
                "from openai import OpenAI\nc = OpenAI(base_url=\"http://PHONE_IP:8080/v1\", api_key=\"KEY\")\nr = c.chat.completions.create(model=\"local\",\n    messages=[{\"role\":\"user\",\"content\":\"hi\"}])\nprint(r.choices[0].message.content)");

        section(root, "Troubleshooting",
                "• \"Android killed the engine\": out of RAM. Close other apps, choose a smaller quant (Q4_0/Q3_K_M), or set Context to 2K in Device.\n"
                        + "• Slow replies: run the Benchmark. Try Q4_0 files, keep the phone cool, and try a lower thread count. Thermal throttling is real on long chats.\n"
                        + "• \"architecture not supported\": the model is newer than the bundled llama.cpp. Rebuild the APK with a newer llama.cpp commit.\n"
                        + "• Download fails at once: the repo is gated, so add your HF token, or the file was renamed, so use Search instead.\n"
                        + "• Engine log (Device tab) shows exactly what llama.cpp printed.", null);
        return col;
    }

    /** The "which model reads which files" table. */
    private void filesSection(LinearLayout root) {
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, "Files: which model reads what", 16, Ui.TEXT, true));
        TextView intro = Ui.text(a, "Tap ＋ in the message box to attach. Documents are turned into text on the phone, so every model can read them. Photos and audio need a model with an adapter (a second, smaller file the app downloads with it).", 13.5f, Ui.DIM, false);
        intro.setPadding(0, dp(6), 0, dp(10));
        c.addView(intro);
        String[][] rows = {
                {"📕 PDF", "All models", "Text PDFs, including password-protected ones. Scanned PDFs (photos of pages) need a vision model."},
                {"📄 Word · PowerPoint · Excel", "All models", ".docx .pptx .xlsx and OpenDocument .odt .odp .ods. Old .doc/.ppt/.xls: save as the new format first."},
                {"🧾 Text · CSV · JSON · code · HTML", "All models", "txt md csv tsv json xml yaml log html and 60+ code types. Best: Qwen2.5 Coder for code, Qwen3 4B for long documents."},
                {"🖼 Photos · screenshots", "Vision models", "Qwen3-VL 2B (reads text in images best), LFM2-VL 1.6B (fast), SmolVLM 500M (tiny), Gemma 3 4B / Gemma 4 E2B (8 GB+ RAM)."},
                {"🎧 Audio", "Audio models", "Ultravox 0.5 (1B): WAV, MP3, FLAC. Phone recordings in M4A/AAC must be converted to WAV/MP3 first."},
        };
        for (String[] r : rows) {
            LinearLayout row = Ui.vbox(a);
            row.setPadding(0, dp(8), 0, dp(8));
            LinearLayout head = Ui.hbox(a);
            head.addView(Ui.text(a, r[0], 14.5f, Ui.TEXT, true), Ui.weight(1));
            head.addView(Ui.badge(a, r[1], r[1].startsWith("All") ? Ui.GOOD : Ui.ACCENT2));
            row.addView(head);
            TextView d = Ui.text(a, r[2], 13, Ui.DIM, false);
            d.setPadding(0, dp(3), 0, 0);
            row.addView(d);
            c.addView(row);
            c.addView(Ui.divider(a));
        }
        TextView tip = Ui.text(a, "Long files: if a document is bigger than the model's memory (context), LocalMind offers to read it in parts: it takes notes on each part, then answers from the notes. The 📄 Summarize use case gives the model a bigger context.", 13, Ui.DIM, false);
        tip.setPadding(0, dp(10), 0, 0);
        c.addView(tip);
        TextView how = Ui.text(a, "How to see what the loaded model reads: the message box ＋ menu says \"This model reads: …\", and the Models page shows 📝 🖼 🎧 badges for every model.", 13, Ui.DIM, false);
        how.setPadding(0, dp(8), 0, 0);
        c.addView(how);
        root.addView(c);
    }

    private void section(LinearLayout root, String title, String body, String code) {
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, title, 16, Ui.TEXT, true));
        TextView t = Ui.text(a, body, 14, Ui.DIM, false);
        t.setPadding(0, dp(6), 0, 0);
        t.setTextIsSelectable(true);
        c.addView(t);
        if (code != null) {
            TextView cv = Ui.text(a, code, 12, Ui.CODE_TEXT, false);
            cv.setTypeface(Typeface.MONOSPACE);
            cv.setBackground(Ui.round(a, Ui.CODE_BG, 10, 0));
            cv.setPadding(dp(10), dp(8), dp(10), dp(8));
            cv.setTextIsSelectable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(8);
            c.addView(cv, lp);
        }
        root.addView(c);
    }
}
