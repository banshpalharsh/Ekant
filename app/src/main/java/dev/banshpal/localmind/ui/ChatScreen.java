package dev.banshpal.localmind.ui;

import android.app.AlertDialog;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dev.banshpal.localmind.EngineManager;
import dev.banshpal.localmind.MainActivity;
import dev.banshpal.localmind.core.GgufInfo;
import dev.banshpal.localmind.core.LlamaClient;
import dev.banshpal.localmind.core.MemoryPlanner;
import dev.banshpal.localmind.core.Preset;

public final class ChatScreen extends Screen {
    private static final class Msg {
        final String role;
        final String content;

        Msg(String role, String content) {
            this.role = role;
            this.content = content;
        }
    }

    private final List<Msg> history = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout list;
    private ScrollView scroll;
    private EditText input;
    private TextView send;
    private TextView info;
    private TextView progress;
    private LinearLayout presetRow;
    private View welcome;
    private volatile boolean generating;
    private LlamaClient activeClient;

    public ChatScreen(MainActivity a) {
        super(a);
    }

    @Override
    protected View build() {
        LinearLayout root = Ui.vbox(a);
        root.setPadding(dp(12), 0, dp(12), dp(8));

        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        presetRow = Ui.hbox(a);
        presetRow.setPadding(0, dp(2), 0, dp(6));
        hs.addView(presetRow);
        root.addView(hs);

        info = Ui.text(a, "", 12, Ui.DIM, false);
        info.setPadding(dp(4), 0, dp(4), dp(6));
        info.setOnClickListener(v -> {
            EngineManager.State s = a.engine().state();
            if (s == EngineManager.State.STOPPED) a.showTab(MainActivity.TAB_MODELS);
            else if (s == EngineManager.State.ERROR) a.showTab(MainActivity.TAB_DEVICE);
        });
        root.addView(info);

        scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        list = Ui.vbox(a);
        list.setPadding(0, dp(4), 0, dp(8));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        progress = Ui.text(a, "", 12, Ui.ACCENT2, false);
        progress.setPadding(dp(4), dp(4), dp(4), dp(4));
        progress.setVisibility(View.GONE);
        root.addView(progress);

        LinearLayout row = Ui.hbox(a);
        row.setGravity(Gravity.BOTTOM);
        input = Ui.input(a, "Message the local model…", true);
        row.addView(input, Ui.weight(1));
        send = Ui.button(a, "Send", true);
        send.setOnClickListener(v -> onSend());
        LinearLayout.LayoutParams sp = Ui.wrap(a, 8);
        row.addView(send, sp);
        root.addView(row);

        renderPresets();
        showWelcome();
        refreshInfo();
        return root;
    }

    @Override
    public void onShow() {
        if (built()) {
            renderPresets();
            refreshInfo();
        }
    }

    @Override
    public void onEngineState(EngineManager.State state, String message) {
        if (built()) refreshInfo();
    }

    // ---- presets ----------------------------------------------------------------------------

    private void renderPresets() {
        presetRow.removeAllViews();
        Preset cur = a.prefs().preset();
        for (Preset p : Preset.values()) {
            TextView c = Ui.chip(a, p.title, p == cur);
            c.setOnClickListener(v -> choosePreset(p));
            presetRow.addView(c);
        }
        TextView edit = Ui.chip(a, "✎ Prompt", false);
        edit.setOnClickListener(v -> editSystemPrompt());
        presetRow.addView(edit);
        TextView fresh = Ui.chip(a, "＋ New chat", false);
        fresh.setOnClickListener(v -> newChat());
        presetRow.addView(fresh);
    }

    private void choosePreset(Preset p) {
        a.prefs().preset(p);
        renderPresets();
        EngineManager e = a.engine();
        if (e.needsReload(p)) {
            int want = e.planContext(e.modelFile(), e.modelInfo(), p);
            new AlertDialog.Builder(a)
                    .setTitle(p.title)
                    .setMessage(p.description + "\n\nThis use case works best with a " + want
                            + "-token context (loaded: " + e.ctx() + "). Reload the model now? It takes a few seconds.")
                    .setPositiveButton("Reload", (d, w) -> e.load(e.modelFile(), e.modelInfo(), p))
                    .setNegativeButton("Keep current", null)
                    .show();
        } else {
            Ui.toast(a, p.description);
        }
    }

    private void editSystemPrompt() {
        Preset p = a.prefs().preset();
        EditText et = Ui.input(a, "System prompt", true);
        et.setText(a.prefs().systemPrompt(p));
        et.setMaxLines(12);
        LinearLayout box = Ui.vbox(a);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        TextView hint = Ui.text(a, "Long instructions are fine: they are processed once, then kept in the KV cache and saved as a prompt snapshot.", 12, Ui.DIM, false);
        hint.setPadding(0, dp(8), 0, 0);
        box.addView(hint);
        new AlertDialog.Builder(a)
                .setTitle("System prompt · " + p.title)
                .setView(box)
                .setPositiveButton("Save", (d, w) -> a.prefs().systemPrompt(p, et.getText().toString().trim()))
                .setNeutralButton("Reset", (d, w) -> a.prefs().systemPrompt(p, p.defaultSystemPrompt))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void newChat() {
        if (generating && activeClient != null) activeClient.cancel();
        history.clear();
        list.removeAllViews();
        welcome = null;
        showWelcome();
    }

    // ---- info line ----------------------------------------------------------------------------

    private void refreshInfo() {
        EngineManager e = a.engine();
        switch (e.state()) {
            case READY: {
                GgufInfo gi = e.modelInfo();
                java.io.File mf = e.modelFile();
                if (mf == null) break;
                String name = gi != null ? gi.displayName(mf.getName()) : mf.getName();
                String q = gi != null ? " · " + gi.quantName() : "";
                info.setText("● " + name + q + " · ctx " + e.ctx() + " · " + e.threads() + " threads"
                        + (e.lan() ? " · LAN on" : "") + "\n" + e.message());
                info.setTextColor(Ui.GOOD);
                break;
            }
            case LOADING:
                info.setText("⏳ " + e.message());
                info.setTextColor(Ui.WARN);
                break;
            case ERROR:
                info.setText("⚠ " + e.message() + "  (tap for log)");
                info.setTextColor(Ui.BAD);
                break;
            default:
                info.setText("No model loaded. Tap here to pick one in Models →");
                info.setTextColor(Ui.DIM);
        }
    }

    private void showWelcome() {
        if (welcome != null || !history.isEmpty()) return;
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, "Private AI, fully on this phone", 17, Ui.TEXT, true));
        TextView t = Ui.text(a, "1. Models → download a recommended model or import a .gguf\n"
                + "2. Pick a use case chip above (Quick chat, Coding, Summarize…)\n"
                + "3. Chat. Nothing leaves the phone.\n\n"
                + "Speed: your instructions are processed once and cached. Follow-up messages only process the new text.", 14, Ui.DIM, false);
        t.setPadding(0, dp(8), 0, 0);
        c.addView(t);
        welcome = c;
        list.addView(c);
    }

    // ---- sending ------------------------------------------------------------------------------

    private void onSend() {
        if (generating) {
            if (activeClient != null) activeClient.cancel();
            return;
        }
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        EngineManager e = a.engine();
        if (e.state() != EngineManager.State.READY || e.client() == null) {
            if (e.state() == EngineManager.State.LOADING) Ui.toast(a, "Model is still loading…");
            else {
                Ui.toast(a, "Load a model first");
                a.showTab(MainActivity.TAB_MODELS);
            }
            return;
        }
        input.setText("");
        if (welcome != null) {
            list.removeView(welcome);
            welcome = null;
        }
        history.add(new Msg("user", text));
        addUserBubble(text);
        AssistantView av = new AssistantView();
        list.addView(av.root);
        scrollToBottom(true);

        Preset p = a.prefs().preset();
        String sys = a.prefs().systemPrompt(p);
        int ctx = e.ctx();
        int maxTokens = Math.min(p.maxTokens, Math.max(64, ctx / 2));
        JSONObject body;
        try {
            JSONArray msgs = new JSONArray();
            if (!sys.isEmpty()) msgs.put(new JSONObject().put("role", "system").put("content", sys));
            int budget = ctx - maxTokens - 48 - MemoryPlanner.estimateTokens(sys);
            int start = history.size();
            int used = 0;
            for (int i = history.size() - 1; i >= 0; i--) {
                int t = MemoryPlanner.estimateTokens(history.get(i).content);
                if (used + t > budget && i < history.size() - 1) break;
                used += t;
                start = i;
            }
            while (start < history.size() - 1 && !"user".equals(history.get(start).role)) start++;
            if (start > 0) av.note("Older messages left out to fit the " + ctx + "-token context.");
            for (int i = start; i < history.size(); i++) {
                msgs.put(new JSONObject().put("role", history.get(i).role).put("content", history.get(i).content));
            }
            body = new JSONObject()
                    .put("messages", msgs)
                    .put("max_tokens", maxTokens)
                    .put("temperature", p.temperature)
                    .put("top_p", p.topP)
                    .put("top_k", p.topK)
                    .put("min_p", p.minP)
                    .put("repeat_penalty", p.repeatPenalty);
            GgufInfo gi = e.modelInfo();
            if (a.prefs().smartThinking() && gi != null && gi.supportsThinking()) {
                // Thinking burns hundreds of tokens before the answer. Only allow it when asked.
                body.put("chat_template_kwargs", new JSONObject().put("enable_thinking", p == Preset.REASON));
            }
        } catch (Exception ex) {
            av.error("Could not build request: " + ex.getMessage());
            return;
        }

        generating = true;
        send.setText("■ Stop");
        final LlamaClient c = e.client();
        activeClient = c;
        final long t0 = System.currentTimeMillis();
        LlamaClient.StreamListener listener = new LlamaClient.StreamListener() {
            @Override
            public void onPromptProgress(int processed, int total, int cached) {
                a.ui(() -> {
                    // processed counts tokens in the KV cache so far, including reused ones
                    int pct = total > 0 ? Math.round(100f * processed / total) : 0;
                    progress.setText(String.format(Locale.US, "Reading prompt… %d%%  (%d new, %d from cache)",
                            Math.min(100, pct), Math.max(0, total - cached), cached));
                    progress.setVisibility(View.VISIBLE);
                });
            }

            @Override
            public void onReasoning(String d) {
                av.appendReasoning(d);
            }

            @Override
            public void onContent(String d) {
                av.appendContent(d);
            }
        };
        a.bg().execute(() -> {
            try {
                LlamaClient.Result r = c.chat(body, listener);
                a.ui(() -> finish(av, r, null, p, sys, System.currentTimeMillis() - t0));
            } catch (Exception ex) {
                a.ui(() -> finish(av, null, ex, p, sys, 0));
            }
        });
    }

    private void finish(AssistantView av, LlamaClient.Result r, Exception ex, Preset p, String sys, long ms) {
        generating = false;
        activeClient = null;
        send.setText("Send");
        progress.setVisibility(View.GONE);
        if (ex != null) {
            String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
            if (a.engine().state() != EngineManager.State.READY) msg = msg + "\n" + a.engine().message();
            av.error(msg);
            return;
        }
        av.done(r.content.toString(), r.reasoning.toString());
        String stats = r.timings != null ? r.timings.summary() : String.format(Locale.US, "%.1fs", ms / 1000.0);
        if (r.cancelled) stats += " · stopped";
        else if ("length".equals(r.finishReason)) stats += " · hit max length";
        av.stats(stats);
        if (r.content.length() > 0) history.add(new Msg("assistant", r.content.toString()));
        if (!r.cancelled && a.prefs().snapshots()) a.engine().maybeSaveSnapshot(p, sys);
        scrollToBottom(false);
    }

    private void addUserBubble(String text) {
        TextView t = Ui.text(a, text, 15, Ui.TEXT, false);
        t.setBackground(Ui.round(a, Ui.USER_BUBBLE, 16, 0));
        t.setPadding(dp(12), dp(9), dp(12), dp(9));
        t.setTextIsSelectable(true);
        t.setMaxWidth((int) (a.getResources().getDisplayMetrics().widthPixels * 0.82));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.END;
        lp.topMargin = dp(10);
        list.addView(t, lp);
    }

    private void scrollToBottom(boolean force) {
        boolean nearBottom = scroll.getScrollY() + scroll.getHeight() >= list.getHeight() - dp(160);
        if (force || nearBottom) scroll.post(() -> scroll.scrollTo(0, list.getHeight()));
    }

    /** One assistant reply: optional thinking block, Markdown body, stats line. */
    private final class AssistantView {
        final LinearLayout root = Ui.vbox(a);
        final TextView thinking = Ui.text(a, "", 13, Ui.DIM, false);
        final TextView body = Ui.text(a, "…", 15, Ui.TEXT, false);
        final TextView footer = Ui.text(a, "", 11, Ui.DIM, false);
        final StringBuilder content = new StringBuilder();
        final StringBuilder reasoning = new StringBuilder();
        boolean renderPending;
        boolean thinkingCollapsed;

        AssistantView() {
            root.setBackground(Ui.round(a, Ui.SURFACE, 16, Ui.STROKE));
            root.setPadding(dp(12), dp(10), dp(12), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(10);
            lp.rightMargin = dp(24);
            root.setLayoutParams(lp);
            thinking.setTypeface(Typeface.defaultFromStyle(Typeface.ITALIC));
            thinking.setVisibility(View.GONE);
            thinking.setPadding(0, 0, 0, dp(8));
            thinking.setOnClickListener(v -> {
                thinkingCollapsed = !thinkingCollapsed;
                renderNow();
            });
            body.setTextIsSelectable(true);
            footer.setPadding(0, dp(6), 0, 0);
            footer.setOnClickListener(v -> Ui.copy(a, "reply", content.toString()));
            root.addView(thinking);
            root.addView(body);
            root.addView(footer);
        }

        void note(String s) {
            footer.setText(s);
        }

        void appendReasoning(String d) {
            synchronized (this) {
                reasoning.append(d);
            }
            schedule();
        }

        void appendContent(String d) {
            synchronized (this) {
                content.append(d);
            }
            schedule();
        }

        private void schedule() {
            handler.post(() -> {
                if (renderPending) return;
                renderPending = true;
                handler.postDelayed(() -> {
                    renderPending = false;
                    renderNow();
                    if (content.length() > 0) progress.setVisibility(View.GONE);
                    scrollToBottom(false);
                }, 60);
            });
        }

        private void renderNow() {
            String c, r;
            synchronized (this) {
                c = content.toString();
                r = reasoning.toString();
            }
            if (!r.isEmpty()) {
                thinking.setVisibility(View.VISIBLE);
                String head = "🧠 Thinking" + (c.isEmpty() ? "…" : "") + (thinkingCollapsed ? "  (tap to show)" : "  (tap to hide)");
                thinking.setText(thinkingCollapsed ? head : head + "\n" + r.trim());
            }
            body.setText(c.isEmpty() ? "…" : Markdown.render(c));
        }

        void done(String c, String r) {
            synchronized (this) {
                content.setLength(0);
                content.append(c);
                reasoning.setLength(0);
                reasoning.append(r);
            }
            if (!r.isEmpty() && !c.isEmpty()) thinkingCollapsed = true;
            renderNow();
            if (c.isEmpty() && r.isEmpty()) body.setText("(no text — try again or raise max length)");
        }

        void stats(String s) {
            footer.setText(s + "  ·  tap to copy");
        }

        void error(String s) {
            body.setText("⚠ " + s);
            body.setTextColor(Ui.BAD);
        }
    }
}
