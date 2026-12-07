package com.banshpallabs.ekant.ui;

import android.graphics.Typeface;
import android.text.InputType;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

import com.banshpallabs.ekant.DeviceProfile;
import com.banshpallabs.ekant.EngineManager;
import com.banshpallabs.ekant.MainActivity;
import com.banshpallabs.ekant.Prefs;
import com.banshpallabs.ekant.core.LlamaClient;
import com.banshpallabs.ekant.core.MemoryPlanner;

public final class DeviceScreen extends Screen {
    private LinearLayout root;
    private TextView logView;
    private TextView benchOut;

    public DeviceScreen(MainActivity a) {
        super(a);
    }

    @Override
    protected View build() {
        LinearLayout col = Ui.vbox(a);
        col.addView(Ui.appBar(a, "Settings", a::showChat));
        ScrollView sv = new ScrollView(a);
        root = Ui.vbox(a);
        root.setPadding(dp(14), 0, dp(14), dp(28));
        sv.addView(root);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        rebuild();
        return col;
    }

    @Override
    public void onShow() {
        if (built()) rebuild();
    }

    @Override
    public void onEngineState(EngineManager.State state, String message) {
        if (built() && logView != null) logView.setText(a.engine().logText(80));
    }

    private void rebuild() {
        root.removeAllViews();
        appearanceCard();
        adsCard();
        chatsCard();
        settingsCard();
        phoneCard();
        lanCard();
        tokenCard();
        benchCard();
        logCard();
    }

    private void phoneCard() {
        DeviceProfile d = DeviceProfile.read(a);
        root.addView(Ui.title(a, "This phone"));
        LinearLayout c = Ui.card(a);
        kv(c, "Chip", d.soc + " (" + d.abi + ")");
        kv(c, "CPU", d.cores + " cores: " + d.clusterSummary());
        kv(c, "Fast cores used", d.recommendedThreads + " (efficiency cores skipped: they slow every token down)");
        kv(c, "Kernel", d.kernelTier());
        kv(c, "ARM features", featureLine(d));
        kv(c, "RAM", MemoryPlanner.human(d.totalRam) + " total · " + MemoryPlanner.human(d.availRam) + " free now");
        kv(c, "Storage", MemoryPlanner.human(a.store().freeSpace()) + " free");
        kv(c, "Best fit", d.recommendation());
        kv(c, "Engine", a.engine().engineBundled() ? "llama.cpp server bundled ✓" : "missing ✗ (build with the CI workflow)");
        root.addView(c);
    }

    private static String featureLine(DeviceProfile d) {
        StringBuilder sb = new StringBuilder();
        String[][] f = {{"asimd", "NEON"}, {"asimddp", "dotprod"}, {"asimdhp", "fp16"}, {"i8mm", "i8mm"},
                {"sve", "SVE"}, {"sve2", "SVE2"}, {"sme", "SME"}};
        for (String[] x : f) {
            sb.append(d.has(x[0]) ? "✓ " : "✗ ").append(x[1]).append("  ");
        }
        return sb.toString().trim();
    }

    private void kv(LinearLayout c, String k, String v) {
        LinearLayout row = Ui.vbox(a);
        row.setPadding(0, dp(4), 0, dp(4));
        row.addView(Ui.text(a, k, 11, Ui.DIM, true));
        TextView t = Ui.text(a, v, 14, Ui.TEXT, false);
        t.setTextIsSelectable(true);
        row.addView(t);
        c.addView(row);
    }

    // ---- appearance + chats --------------------------------------------------------------------

    private void appearanceCard() {
        root.addView(Ui.title(a, "Appearance"));
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, "Theme", 13, Ui.TEXT, true));
        String[] tl = {"System", "Dark", "Light"};
        int[] tv = {0, 1, 2};
        int before = a.prefs().theme();
        c.addView(chipRow(tl, tv, before, v -> {
            if (v == a.prefs().theme()) return;
            a.prefs().theme(v);
            a.applyThemeNow();
        }));
        c.addView(Ui.space(a, 8));
        c.addView(Ui.text(a, "Accent", 13, Ui.TEXT, true));
        LinearLayout accents = Ui.hbox(a);
        accents.setPadding(0, dp(8), 0, dp(4));
        int cur = a.prefs().accent();
        int[][] sw = {{0xFF3B82F6, 0xFF6366F1}, {0xFF22C55E, 0xFF10B981}, {0xFF8B5CF6, 0xFFEC4899}};
        for (int i = 0; i < Ui.ACCENT_NAMES.length; i++) {
            final int idx = i;
            LinearLayout opt = Ui.hbox(a);
            opt.setPadding(dp(8), dp(6), dp(14), dp(6));
            opt.setBackground(Ui.ripple(a, i == cur ? Ui.SURFACE2 : 0x00000000, 20, i == cur ? Ui.ACCENT : Ui.STROKE));
            android.widget.ImageView dot = new android.widget.ImageView(a);
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR, sw[i]);
            g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dot.setImageDrawable(g);
            opt.addView(dot, new LinearLayout.LayoutParams(dp(20), dp(20)));
            opt.addView(Ui.text(a, "  " + Ui.ACCENT_NAMES[i], 13.5f, Ui.TEXT, i == cur));
            opt.setOnClickListener(v -> {
                if (idx == a.prefs().accent()) return;
                a.prefs().accent(idx);
                a.applyThemeNow();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            accents.addView(opt, lp);
        }
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(accents);
        c.addView(hs);
        root.addView(c);
    }

    private void adsCard() {
        root.addView(Ui.title(a, "Ads & privacy"));
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, "Ads keep Ekant free. They never appear inside a chat or while a reply is being written. Your chats and files are never shared with advertisers.", 12.5f, Ui.DIM, false));
        if (a.ads().adFree()) {
            String until = android.text.format.DateFormat.getTimeFormat(a).format(new java.util.Date(a.ads().adFreeUntil()));
            TextView t = Ui.text(a, "No ads until " + until, 14, Ui.ACCENT, true);
            t.setPadding(0, dp(8), 0, 0);
            c.addView(t);
        }
        TextView watch = Ui.button(a, a.ads().adFree() ? "Watch a video: 2 more hours without ads" : "Watch a video: no ads for 2 hours", true);
        watch.setOnClickListener(v -> a.ads().watchForAdFree());
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = dp(10);
        c.addView(watch, lp);
        if (a.ads().privacyOptionsRequired()) {
            TextView privacy = Ui.button(a, "Privacy choices (ads consent)", false);
            privacy.setOnClickListener(v -> a.ads().showPrivacyOptions());
            LinearLayout.LayoutParams pl = Ui.matchWrap();
            pl.topMargin = dp(8);
            c.addView(privacy, pl);
        }
        TextView policy = Ui.button(a, "Privacy policy", false);
        policy.setOnClickListener(v -> {
            try {
                a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(com.banshpallabs.ekant.Brand.PRIVACY_URL)));
            } catch (Exception e) {
                Ui.toast(a, com.banshpallabs.ekant.Brand.PRIVACY_URL);
            }
        });
        LinearLayout.LayoutParams ppl = Ui.matchWrap();
        ppl.topMargin = dp(8);
        c.addView(policy, ppl);
        root.addView(c);
        a.ads().setOnAdFreeChanged(() -> {
            if (built()) rebuild();
        });
    }

    private void chatsCard() {
        root.addView(Ui.title(a, "Chats"));
        LinearLayout c = Ui.card(a);
        TextView info = Ui.text(a, "Counting…", 13.5f, Ui.TEXT, false);
        c.addView(info);
        c.addView(Ui.text(a, "Chats and their files are stored only on this phone, inside the app. Uninstalling the app deletes them.", 12, Ui.DIM, false));
        TextView del = Ui.button(a, "Delete all chats", false);
        del.setTextColor(Ui.BAD);
        del.setOnClickListener(v -> Ui.dialog(a).setTitle("Delete all chats?")
                .setMessage("Every chat and attached file will be deleted from this phone. This cannot be undone.")
                .setPositiveButton("Delete all", (d, w) -> a.bg().execute(() -> {
                    int n = a.chats().deleteAll();
                    a.ui(() -> {
                        Ui.toast(a, "Deleted " + n + " chats");
                        a.chatScreen().newChat();
                        rebuild();
                    });
                }))
                .setNegativeButton("Cancel", null).show());
        LinearLayout.LayoutParams lp = Ui.wrap(a, 0);
        lp.topMargin = dp(10);
        c.addView(del, lp);
        root.addView(c);
        a.bg().execute(() -> {
            int n = a.chats().list().size();
            long size = a.chats().sizeOnDisk();
            a.ui(() -> info.setText(n + (n == 1 ? " chat" : " chats") + " · " + MemoryPlanner.human(size)));
        });
    }

    // ---- settings ----------------------------------------------------------------------------

    private void settingsCard() {
        Prefs p = a.prefs();
        root.addView(Ui.title(a, "Speed & memory"));
        LinearLayout c = Ui.card(a);

        c.addView(Ui.text(a, "Threads", 13, Ui.TEXT, true));
        int auto = a.engine().device().recommendedThreads;
        String[] tl = {"Auto (" + auto + ")", "1", "2", "3", "4", "5", "6", "8"};
        int[] tv = {0, 1, 2, 3, 4, 5, 6, 8};
        c.addView(chipRow(tl, tv, p.threads(), v -> p.threads(v)));

        c.addView(Ui.space(a, 8));
        c.addView(Ui.text(a, "Context size (tokens of memory per chat)", 13, Ui.TEXT, true));
        String[] cl = {"Auto", "1K", "2K", "4K", "8K", "16K", "32K"};
        int[] cv = {0, 1024, 2048, 4096, 8192, 16384, 32768};
        c.addView(chipRow(cl, cv, p.ctxOverride(), v -> p.ctxOverride(v)));
        TextView ctxHint = Ui.text(a, "Auto = the use case's size, reduced until the model plus cache fits in RAM. Bigger context costs RAM, not speed, until you fill it.", 12, Ui.DIM, false);
        c.addView(ctxHint);

        c.addView(Ui.space(a, 6));
        c.addView(toggle("Compress KV cache (q8_0 + flash attention) — half the memory, ~2× context", p.kvQuant(), p::kvQuant));
        c.addView(toggle("Prompt snapshots — save the processed system prompt to disk, next load skips it", p.snapshots(), p::snapshots));
        c.addView(toggle("Smart thinking — turn off <think> in Qwen3-style models except in 🧠 Reasoning", p.smartThinking(), p::smartThinking));
        c.addView(toggle("Load the last model when the app opens", p.autoLoad(), p::autoLoad));
        c.addView(toggle("Load image/audio adapters when a model has one (uses extra RAM)", p.loadAdapters(), p::loadAdapters));

        EngineManager e = a.engine();
        if (e.modelFile() != null && e.state() != EngineManager.State.STOPPED) {
            TextView reload = Ui.button(a, "Apply now (reload model)", true);
            reload.setOnClickListener(v -> {
                e.load(e.modelFile(), e.modelInfo(), a.prefs().preset());
                a.showChat();
            });
            LinearLayout.LayoutParams lp = Ui.wrap(a, 0);
            lp.topMargin = dp(8);
            c.addView(reload, lp);
        } else {
            c.addView(Ui.text(a, "Changes apply the next time a model is loaded.", 12, Ui.DIM, false));
        }
        root.addView(c);
    }

    private interface IntSink {
        void set(int v);
    }

    private interface BoolSink {
        void set(boolean v);
    }

    private View chipRow(String[] labels, int[] values, int current, IntSink sink) {
        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout row = Ui.hbox(a);
        row.setPadding(0, dp(6), 0, dp(6));
        for (int i = 0; i < labels.length; i++) {
            final int v = values[i];
            TextView chip = Ui.chip(a, labels[i], v == current);
            chip.setOnClickListener(x -> {
                sink.set(v);
                rebuild();
            });
            row.addView(chip);
        }
        hs.addView(row);
        return hs;
    }

    private Switch toggle(String label, boolean on, BoolSink sink) {
        Switch s = Ui.toggle(a, label, on);
        s.setOnCheckedChangeListener((b, checked) -> sink.set(checked));
        return s;
    }

    // ---- LAN server --------------------------------------------------------------------------

    private void lanCard() {
        Prefs p = a.prefs();
        EngineManager e = a.engine();
        root.addView(Ui.title(a, "Phone as an AI server (Wi-Fi)"));
        LinearLayout c = Ui.card(a);
        Switch s = Ui.toggle(a, "Share the model on the local network (OpenAI-compatible API + web chat)", p.lanServer());
        s.setOnCheckedChangeListener((b, checked) -> {
            p.lanServer(checked);
            rebuild();
        });
        c.addView(s);
        if (p.lanServer()) {
            if (e.state() == EngineManager.State.READY && e.lan()) {
                List<String> urls = e.lanUrls();
                String url = urls.isEmpty() ? "http://<phone-ip>:" + e.port() : urls.get(0);
                String key = p.apiKey();
                String curl = "curl " + url + "/v1/chat/completions \\\n  -H \"Authorization: Bearer " + key + "\" \\\n"
                        + "  -H \"Content-Type: application/json\" \\\n  -d '{\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}]}'";
                TextView info = Ui.text(a, "Open in a laptop browser on the same Wi-Fi:\n" + android.text.TextUtils.join("\n", urls)
                        + "\n\nAPI key: " + key + "\n\nOpenAI base URL: " + url + "/v1", 13, Ui.TEXT, false);
                info.setTextIsSelectable(true);
                c.addView(info);
                TextView code = Ui.text(a, curl, 11, Ui.CODE_TEXT, false);
                code.setTypeface(Typeface.MONOSPACE);
                code.setBackground(Ui.round(a, Ui.CODE_BG, 10, 0));
                code.setPadding(dp(10), dp(8), dp(10), dp(8));
                code.setTextIsSelectable(true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(8);
                c.addView(code, lp);
                LinearLayout row = Ui.hbox(a);
                row.setPadding(0, dp(8), 0, 0);
                TextView cu = Ui.button(a, "Copy URL", false);
                cu.setOnClickListener(v -> Ui.copy(a, "url", url));
                TextView ck = Ui.button(a, "Copy key", false);
                ck.setOnClickListener(v -> Ui.copy(a, "key", key));
                TextView cc = Ui.button(a, "Copy curl", false);
                cc.setOnClickListener(v -> Ui.copy(a, "curl", curl));
                row.addView(cu);
                row.addView(ck, Ui.wrap(a, 8));
                row.addView(cc, Ui.wrap(a, 8));
                c.addView(row);
            } else {
                c.addView(Ui.text(a, "Load (or reload) a model to start sharing. Port " + EngineManager.LAN_PORT
                        + ", protected by an API key. Anyone on this Wi-Fi with the key can use the model.", 12, Ui.DIM, false));
            }
        } else {
            c.addView(Ui.text(a, "Off: the engine only listens on 127.0.0.1 inside the phone.", 12, Ui.DIM, false));
        }
        root.addView(c);
    }

    private void tokenCard() {
        root.addView(Ui.title(a, "Hugging Face token (optional)"));
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, "Only needed for gated repos (official Llama/Gemma). Accept the license on huggingface.co first. Stored only on this phone.", 12, Ui.DIM, false));
        LinearLayout row = Ui.hbox(a);
        row.setPadding(0, dp(8), 0, 0);
        EditText et = Ui.input(a, "hf_…", false);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        et.setText(a.prefs().hfToken());
        row.addView(et, Ui.weight(1));
        TextView save = Ui.button(a, "Save", false);
        save.setOnClickListener(v -> {
            a.prefs().hfToken(et.getText().toString());
            Ui.toast(a, "Saved");
        });
        row.addView(save, Ui.wrap(a, 8));
        c.addView(row);
        root.addView(c);
    }

    // ---- benchmark ---------------------------------------------------------------------------

    private void benchCard() {
        root.addView(Ui.title(a, "Benchmark"));
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, "Measures how fast this phone reads a prompt (prefill) and writes a reply (generation) with the loaded model.", 12, Ui.DIM, false));
        TextView run = Ui.button(a, "Run benchmark", true);
        LinearLayout.LayoutParams lp = Ui.wrap(a, 0);
        lp.topMargin = dp(8);
        c.addView(run, lp);
        benchOut = Ui.text(a, "", 14, Ui.TEXT, false);
        benchOut.setPadding(0, dp(8), 0, 0);
        c.addView(benchOut);
        run.setOnClickListener(v -> runBench());
        root.addView(c);
    }

    private void runBench() {
        EngineManager e = a.engine();
        LlamaClient c = e.client();
        if (e.state() != EngineManager.State.READY || c == null) {
            Ui.toast(a, "Load a model first");
            return;
        }
        benchOut.setText("Running… (about 10-60 s)");
        StringBuilder prompt = new StringBuilder("Summarize the following notes in two sentences.\n");
        String para = "On-device language models trade raw quality for privacy, zero latency to the cloud and offline availability. "
                + "Their speed depends on memory bandwidth for generation and on compute for reading the prompt. ";
        for (int i = 0; i < 8; i++) prompt.append(para);
        a.bg().execute(() -> {
            try {
                JSONObject body = new JSONObject()
                        .put("messages", new JSONArray().put(new JSONObject().put("role", "user").put("content", prompt.toString())))
                        .put("max_tokens", 64)
                        .put("temperature", 0)
                        .put("ignore_eos", true)
                        .put("cache_prompt", false)
                        .put("chat_template_kwargs", new JSONObject().put("enable_thinking", false));
                LlamaClient.Result r = c.chat(body, null);
                LlamaClient.Timings t = r.timings;
                String out = t == null ? "No timings returned" : String.format(Locale.US,
                        "Prefill: %.1f tokens/s (%d tokens)\nGeneration: %.1f tokens/s (%d tokens)\n\n"
                                + "A 1,000-token prompt takes ~%.0f s to read the first time.\n"
                                + "After that it comes from the cache, so follow-ups start almost instantly.",
                        t.promptPerSec, t.promptN, t.predictedPerSec, t.predictedN,
                        t.promptPerSec > 0 ? 1000 / t.promptPerSec : 0);
                a.ui(() -> benchOut.setText(out));
            } catch (Exception ex) {
                a.ui(() -> benchOut.setText("⚠ " + ex.getMessage()));
            }
        });
    }

    // ---- log -----------------------------------------------------------------------------------

    private void logCard() {
        root.addView(Ui.title(a, "Engine log"));
        LinearLayout c = Ui.card(a);
        logView = Ui.text(a, a.engine().logText(80), 10, Ui.DIM, false);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        c.addView(logView);
        LinearLayout row = Ui.hbox(a);
        row.setPadding(0, dp(8), 0, 0);
        TextView refresh = Ui.button(a, "Refresh", false);
        refresh.setOnClickListener(v -> logView.setText(a.engine().logText(80)));
        TextView copy = Ui.button(a, "Copy full log", false);
        copy.setOnClickListener(v -> Ui.copy(a, "engine log", a.engine().logText(500)));
        row.addView(refresh);
        row.addView(copy, Ui.wrap(a, 8));
        c.addView(row);
        root.addView(c);
    }
}
