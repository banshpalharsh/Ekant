package com.banshpallabs.ekant.ui;

import android.app.Dialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.banshpallabs.ekant.Brand;
import com.banshpallabs.ekant.EngineManager;
import com.banshpallabs.ekant.FileIngest;
import com.banshpallabs.ekant.MainActivity;
import com.banshpallabs.ekant.ModelStore;
import com.banshpallabs.ekant.R;
import com.banshpallabs.ekant.core.GgufInfo;
import com.banshpallabs.ekant.core.LlamaClient;
import com.banshpallabs.ekant.core.MemoryPlanner;
import com.banshpallabs.ekant.core.Preset;
import com.banshpallabs.ekant.core.chat.Attachment;
import com.banshpallabs.ekant.core.chat.ChatSession;
import com.banshpallabs.ekant.core.chat.ChatStore;
import com.banshpallabs.ekant.core.chat.Conversation;
import com.banshpallabs.ekant.core.files.PdfText;

/** The main screen: conversation, composer with attachments, model + use-case pickers. */
public final class ChatScreen extends Screen {
    /** A file in the composer, before sending. */
    private static final class Pending {
        String name;
        Attachment att;      // null while reading
        View chip;
    }

    private final ChatStore store;
    private Conversation conv;
    private final List<Pending> pending = new ArrayList<>();
    private ChatSession session;
    private volatile boolean generating;
    private MessageViews.Assistant lastAv;

    private ScrollView scroll;
    private LinearLayout list;
    private TextView modelName;
    private ImageView statusDot;
    private EditText input;
    private HorizontalScrollView chipsScroll;
    private LinearLayout chipsRow;
    private ImageView send;
    private TextView presetLabel;
    private ImageView scrollDown;
    private LinearLayout composer;

    public ChatScreen(MainActivity a) {
        super(a);
        store = a.chats();
    }

    public Conversation conversation() {
        return conv;
    }

    // =========================================================================================
    // Layout
    // =========================================================================================

    @Override
    protected View build() {
        FrameLayout root = new FrameLayout(a);
        LinearLayout col = Ui.vbox(a);

        // top bar: [menu]  ( • model ⌄ )  [new chat]
        LinearLayout top = Ui.hbox(a);
        top.setPadding(dp(12), dp(8), dp(12), dp(8));
        ImageView menu = Ui.glassButton(a, R.drawable.ic_menu, "Chats");
        menu.setOnClickListener(v -> a.openDrawer());
        top.addView(menu);
        LinearLayout pill = Ui.hbox(a);
        pill.setGravity(Gravity.CENTER);
        pill.setPadding(dp(14), dp(9), dp(10), dp(9));
        pill.setBackground(Ui.ripple(a, Ui.SURFACE, 22, Ui.STROKE));
        statusDot = new ImageView(a);
        statusDot.setImageDrawable(Ui.round(a, Ui.DIM, 4, 0));
        pill.addView(statusDot, new LinearLayout.LayoutParams(dp(8), dp(8)));
        modelName = Ui.oneLine(Ui.text(a, Brand.NAME, 15, Ui.TEXT, true));
        modelName.setPadding(dp(8), 0, dp(4), 0);
        modelName.setMaxWidth(a.getResources().getDisplayMetrics().widthPixels - dp(190));
        pill.addView(modelName);
        pill.addView(Ui.icon(a, R.drawable.ic_chevron_down, Ui.DIM, 16));
        pill.setOnClickListener(v -> showModelSheet());
        LinearLayout pillWrap = Ui.hbox(a);
        pillWrap.setGravity(Gravity.CENTER);
        pillWrap.addView(pill);
        top.addView(pillWrap, Ui.weight(1));
        ImageView newChat = Ui.glassButton(a, R.drawable.ic_new_chat, "New chat");
        newChat.setOnClickListener(v -> a.newChatByUser());
        top.addView(newChat);
        col.addView(top);

        scroll = new ScrollView(a);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        list = Ui.vbox(a);
        list.setPadding(dp(18), dp(4), dp(18), dp(20));
        scroll.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        composer = buildComposer();
        col.addView(composer);
        TextView note = Ui.text(a, "On-device AI · answers can be wrong", 11, Ui.DIM, false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, dp(6), 0, dp(6));
        col.addView(note, Ui.matchWrap());
        root.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        scrollDown = Ui.glassButton(a, R.drawable.ic_chevron_down, "Scroll to bottom");
        scrollDown.setElevation(dp(3));
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        int pd = dp(9);
        scrollDown.setPadding(pd, pd, pd, pd);
        scrollDown.setLayoutParams(sl);
        scrollDown.setVisibility(View.GONE);
        scrollDown.setOnClickListener(v -> scrollToBottom(true));
        root.addView(scrollDown);
        composer.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) scrollDown.getLayoutParams();
            int want = (col.getHeight() - t) + dp(10);
            if (p.bottomMargin != want) {
                p.bottomMargin = want;
                scrollDown.setLayoutParams(p);
            }
        });
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> updateScrollDown());

        showEmpty();
        refreshTop();
        return root;
    }

    private LinearLayout buildComposer() {
        LinearLayout box = Ui.vbox(a);
        box.setBackground(Ui.round(a, Ui.SURFACE, 28, Ui.STROKE));
        box.setElevation(dp(2));
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.leftMargin = dp(12);
        lp.rightMargin = dp(12);
        lp.topMargin = dp(4);
        box.setLayoutParams(lp);

        chipsScroll = new HorizontalScrollView(a);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        chipsRow = Ui.hbox(a);
        chipsRow.setPadding(dp(12), dp(12), dp(12), 0);
        chipsScroll.addView(chipsRow);
        chipsScroll.setVisibility(View.GONE);
        box.addView(chipsScroll);

        input = new EditText(a);
        input.setBackground(null);
        input.setHint("Message " + Brand.NAME);
        input.setHintTextColor(Ui.DIM);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setMaxLines(7);
        input.setMinHeight(dp(44));
        input.setPadding(dp(18), dp(14), dp(18), dp(4));
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) {}
            public void afterTextChanged(Editable e) { updateSend(); }
        });
        box.addView(input, Ui.matchWrap());

        LinearLayout row = Ui.hbox(a);
        row.setPadding(dp(10), dp(4), dp(10), dp(10));
        ImageView attach = Ui.iconButton(a, R.drawable.ic_plus, Ui.TEXT, "Attach");
        attach.setBackground(Ui.ripple(a, 0x00000000, 18, Ui.STROKE));
        int p = dp(8);
        attach.setPadding(p, p, p, p);
        row.addView(attach, new LinearLayout.LayoutParams(dp(36), dp(36)));
        attach.setOnClickListener(v -> showAttachSheet());

        LinearLayout preset = Ui.hbox(a);
        preset.setBackground(Ui.ripple(a, 0x00000000, 18, Ui.STROKE));
        preset.setPadding(dp(12), dp(7), dp(8), dp(7));
        presetLabel = Ui.oneLine(Ui.text(a, "", 13, Ui.TEXT, true));
        preset.addView(presetLabel);
        preset.addView(Ui.icon(a, R.drawable.ic_chevron_down, Ui.DIM, 16));
        preset.setContentDescription("Use case");
        preset.setOnClickListener(v -> showPresetSheet());
        row.addView(preset, Ui.wrap(a, 8));

        // Spacer: must have a fixed height. A plain View with WRAP_CONTENT height grows to the
        // full available height, which made the composer cover the whole screen.
        row.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));

        ImageView mic = Ui.iconButton(a, R.drawable.ic_mic, Ui.DIM, "Voice typing");
        mic.setPadding(p, p, p, p);
        mic.setOnClickListener(v -> a.voiceInput());
        row.addView(mic, new LinearLayout.LayoutParams(dp(38), dp(38)));

        send = new ImageView(a);
        int sp = dp(9);
        send.setPadding(sp, sp, sp, sp);
        send.setContentDescription("Send");
        send.setOnClickListener(v -> onSend());
        LinearLayout.LayoutParams sl = new LinearLayout.LayoutParams(dp(40), dp(40));
        sl.leftMargin = dp(6);
        row.addView(send, sl);
        box.addView(row, Ui.matchWrap());
        updatePresetLabel();
        updateSend();
        return box;
    }

    /** Voice typing result from MainActivity. */
    public void appendVoice(String text) {
        String cur = input.getText().toString();
        setComposerText(cur.isEmpty() ? text : cur.trim() + " " + text);
    }

    private void updateSend() {
        if (send == null) return;
        boolean can = input.getText().toString().trim().length() > 0 || !pending.isEmpty();
        if (generating) {
            send.setImageResource(R.drawable.ic_stop);
            send.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.dark ? 0xFF0B0F19 : 0xFFFFFFFF));
            send.setBackground(Ui.ripple(a, Ui.TEXT, 20, 0));
            send.setContentDescription("Stop");
        } else {
            send.setImageResource(R.drawable.ic_send);
            send.setImageTintList(android.content.res.ColorStateList.valueOf(can ? Ui.ON_ACCENT : Ui.DIM));
            send.setBackground(can ? Ui.gradientRipple(a, 20) : Ui.ripple(a, Ui.SURFACE2, 20, 0));
            send.setContentDescription("Send");
        }
    }

    private void updatePresetLabel() {
        if (presetLabel != null) presetLabel.setText(a.prefs().preset().title);
    }

    // =========================================================================================
    // Top bar + empty state
    // =========================================================================================

    @Override
    public void onShow() {
        if (built()) {
            refreshTop();
            updatePresetLabel();
            if (conv == null || conv.messages.isEmpty()) showEmpty();
        }
    }

    @Override
    public void onEngineState(EngineManager.State state, String message) {
        if (!built()) return;
        refreshTop();
        if (conv == null || conv.messages.isEmpty()) showEmpty();
        if (heroOrb != null) heroOrb.setBusy(state == EngineManager.State.LOADING);
    }

    private void refreshTop() {
        EngineManager e = a.engine();
        int color;
        String name;
        switch (e.state()) {
            case READY: color = Ui.GOOD; name = modelLabel(); break;
            case LOADING: color = Ui.WARN; name = "Loading model…"; break;
            case ERROR: color = Ui.BAD; name = "Engine error"; break;
            default: color = Ui.DIM; name = "Choose a model";
        }
        statusDot.setImageDrawable(Ui.round(a, color, 4, 0));
        modelName.setText(name);
    }

    private String modelLabel() {
        EngineManager e = a.engine();
        File f = e.modelFile();
        if (f == null) return Brand.NAME;
        GgufInfo gi = e.modelInfo();
        String n = gi != null ? gi.displayName(f.getName()) : f.getName();
        return n.replace(".gguf", "");
    }

    private OrbView heroOrb;

    private void showEmpty() {
        if (list == null) return;
        list.removeAllViews();
        list.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout v = Ui.vbox(a);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setPadding(0, 0, 0, dp(12));

        heroOrb = new OrbView(a, true);
        heroOrb.setBusy(a.engine().state() == EngineManager.State.LOADING);
        v.addView(heroOrb, new LinearLayout.LayoutParams(dp(230), dp(230)));

        TextView h = Ui.text(a, greeting(), 26, Ui.TEXT, true);
        h.setGravity(Gravity.CENTER);
        h.setLetterSpacing(-0.01f);
        h.setPadding(dp(8), 0, dp(8), dp(6));
        v.addView(h, Ui.matchWrap());

        EngineManager e = a.engine();
        TextView status = Ui.text(a, "", 13.5f, Ui.DIM, false);
        status.setGravity(Gravity.CENTER);
        switch (e.state()) {
            case READY:
                status.setText("Private · runs on this phone · reads " + capsText(e));
                break;
            case LOADING:
                status.setText("Waking up " + modelLabel() + "… you can start typing.");
                break;
            case ERROR:
                status.setText(e.message());
                status.setTextColor(Ui.BAD);
                break;
            default:
                status.setText("Private AI that runs fully on your phone. Pick a model to begin.");
        }
        v.addView(status, Ui.matchWrap());
        if (e.state() == EngineManager.State.STOPPED || e.state() == EngineManager.State.ERROR) {
            boolean none = a.store().localModels().isEmpty();
            TextView pick = Ui.button(a, none ? "Download a model" : "Choose a model", true);
            pick.setPadding(dp(22), dp(11), dp(22), dp(11));
            pick.setOnClickListener(x -> {
                if (none) a.showModels();
                else showModelSheet();
            });
            LinearLayout.LayoutParams lp = Ui.wrap(a, 0);
            lp.topMargin = dp(18);
            v.addView(pick, lp);
        }

        FlowLayout chips = new FlowLayout(a, dp(8), dp(8));
        chips.setPadding(0, dp(26), 0, 0);
        Object[][] items = {
                {R.drawable.ic_code, "Code"},
                {R.drawable.ic_file, "Summarize a PDF"},
                e.vision() ? new Object[]{R.drawable.ic_image, "Describe a photo"} : new Object[]{R.drawable.ic_globe, "Translate"},
                {R.drawable.ic_bulb, "Brainstorm"},
                {R.drawable.ic_sparkle, "Solve step by step"},
                {R.drawable.ic_edit, "Write an email"}};
        for (Object[] it : items) {
            LinearLayout chip = Ui.hbox(a);
            chip.setBackground(Ui.ripple(a, Ui.SURFACE, 20, Ui.STROKE));
            chip.setPadding(dp(13), dp(9), dp(15), dp(9));
            chip.addView(Ui.icon(a, (Integer) it[0], Ui.ACCENT2, 16));
            TextView t = Ui.text(a, "  " + it[1], 13.5f, Ui.TEXT, false);
            chip.addView(t);
            final String key = (String) it[1];
            chip.setOnClickListener(x -> suggestion(key));
            chips.addView(chip);
        }
        v.addView(chips, Ui.matchWrap());
        list.addView(v, Ui.matchWrap());
        if (scrollDown != null) scrollDown.setVisibility(View.GONE);
    }

    private static String greeting() {
        int h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        if (h >= 5 && h < 12) return "Good morning.\nHow can I help you today?";
        if (h >= 12 && h < 17) return "Good afternoon.\nHow can I help you today?";
        if (h >= 17 && h < 23) return "Good evening.\nHow can I help you today?";
        return "How can I help you today?";
    }

    private static String capsText(EngineManager e) {
        return "text & documents" + (e.vision() ? " · images" : "") + (e.audio() ? " · audio" : "");
    }

    private void suggestion(String key) {
        switch (key) {
            case "Summarize a PDF":
                setPreset(Preset.SUMMARIZE, false);
                a.pickAttachments(MainActivity.ATTACH_DOCS);
                break;
            case "Code":
                setPreset(Preset.CODE, false);
                setComposerText("Explain what this code does:\n\n");
                break;
            case "Describe a photo":
                a.pickAttachments(MainActivity.ATTACH_PHOTOS);
                setComposerText("Describe this photo in detail.");
                break;
            case "Translate":
                setPreset(Preset.TRANSLATE, false);
                setComposerText("Translate to Hindi: ");
                break;
            case "Brainstorm":
                setPreset(Preset.CREATIVE, false);
                setComposerText("Give me 10 creative ideas for ");
                break;
            case "Write an email":
                setPreset(Preset.QUICK, false);
                setComposerText("Write a short, polite email to ");
                break;
            default:
                setPreset(Preset.REASON, false);
                setComposerText("Solve step by step: ");
        }
    }

    public void setComposerText(String t) {
        input.setText(t);
        input.setSelection(t.length());
        input.requestFocus();
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(input, 0);
    }

    // =========================================================================================
    // Conversations
    // =========================================================================================

    public void newChat() {
        stopGenerating();
        conv = null;
        pending.clear();
        renderChips();
        input.setText("");
        showEmpty();
        a.refreshDrawer();
    }

    public void openChat(String id) {
        stopGenerating();
        a.bg().execute(() -> {
            try {
                Conversation c = store.load(id);
                a.ui(() -> {
                    conv = c;
                    pending.clear();
                    renderChips();
                    renderAll();
                    a.prefs().lastChat(id);
                    a.refreshDrawer();
                });
            } catch (Exception e) {
                a.ui(() -> Ui.toast(a, "Could not open chat: " + e.getMessage()));
            }
        });
    }

    /** Called when the open chat was deleted from the drawer. */
    public void onChatDeleted(String id) {
        if (conv != null && id.equals(conv.id)) newChat();
    }

    private void renderAll() {
        list.removeAllViews();
        list.setGravity(Gravity.TOP);
        if (conv == null || conv.messages.isEmpty()) {
            showEmpty();
            return;
        }
        for (int i = 0; i < conv.messages.size(); i++) {
            Conversation.Message m = conv.messages.get(i);
            if ("user".equals(m.role)) list.addView(userView(m));
            else {
                MessageViews.Assistant av = assistantView(m, i == conv.messages.size() - 1);
                list.addView(av.root);
                lastAv = av;
            }
        }
        scroll.post(() -> scroll.scrollTo(0, list.getHeight()));
    }

    // =========================================================================================
    // Message views
    // =========================================================================================

    private View userView(Conversation.Message m) {
        LinearLayout box = Ui.vbox(a);
        box.setGravity(Gravity.END);
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.topMargin = dp(18);
        box.setLayoutParams(lp);
        int maxW = (int) (a.getResources().getDisplayMetrics().widthPixels * 0.80);
        for (Attachment at : m.attachments) {
            View v;
            if (at.kind == Attachment.Kind.IMAGE) {
                byte[] b = at.pendingBytes;
                if (b == null && at.file != null && conv != null) {
                    try {
                        b = store.readBytes(conv, at.file);
                    } catch (Exception ignored) {
                    }
                }
                v = b != null ? MessageViews.thumbnail(a, b, 200) : MessageViews.fileCard(a, at, null);
            } else {
                v = MessageViews.fileCard(a, at, null);
                ((LinearLayout) v).setMinimumWidth(dp(200));
            }
            LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            al.bottomMargin = dp(6);
            if (v instanceof LinearLayout) ((LinearLayout) v).setLayoutParams(al);
            box.addView(v, al);
            if (v instanceof LinearLayout) v.getLayoutParams().width = Math.min(maxW, dp(280));
        }
        if (!m.content.trim().isEmpty()) {
            TextView t = Ui.text(a, m.content, 16, Ui.ON_ACCENT, false);
            android.graphics.drawable.GradientDrawable bubble = Ui.gradient(a, 0);
            float r = dp(22), small = dp(6);
            bubble.setCornerRadii(new float[]{r, r, r, r, small, small, r, r});
            t.setBackground(bubble);
            t.setPadding(dp(16), dp(11), dp(16), dp(11));
            t.setMaxWidth(maxW);
            t.setLineSpacing(dp(2), 1.1f);
            t.setOnLongClickListener(v -> {
                userMessageMenu(m);
                return true;
            });
            box.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return box;
    }

    private void userMessageMenu(Conversation.Message m) {
        LinearLayout v = Ui.vbox(a);
        Dialog[] d = new Dialog[1];
        LinearLayout copy = Ui.sheetRow(a, R.drawable.ic_copy, "Copy", null, true, null);
        copy.setOnClickListener(x -> {
            Ui.copy(a, "message", m.content);
            d[0].dismiss();
        });
        v.addView(copy);
        LinearLayout edit = Ui.sheetRow(a, R.drawable.ic_edit, "Edit and resend", "Replies after this message are removed", !generating, null);
        edit.setOnClickListener(x -> {
            d[0].dismiss();
            editMessage(m);
        });
        v.addView(edit);
        d[0] = Ui.sheet(a, v);
    }

    private void editMessage(Conversation.Message m) {
        if (conv == null) return;
        int idx = conv.messages.indexOf(m);
        if (idx < 0) return;
        while (conv.messages.size() > idx) conv.messages.remove(conv.messages.size() - 1);
        pending.clear();
        for (Attachment at : m.attachments) {
            Pending p = new Pending();
            p.name = at.name;
            p.att = at;
            pending.add(p);
        }
        renderChips();
        saveAsync();
        renderAll();
        setComposerText(m.content);
    }

    private MessageViews.Assistant assistantView(Conversation.Message m, boolean isLast) {
        MessageViews.Assistant av = new MessageViews.Assistant(a);
        av.setModelName(m.model);
        av.finish(m.content, m.reasoning, m.thinkMs, shortStats(m));
        if (!m.error.isEmpty()) av.showError(m.error);
        wireActions(av, m, isLast);
        if (m.feedback == -2) av.setHidden(true, null);
        return av;
    }

    private void wireActions(MessageViews.Assistant av, Conversation.Message m, boolean isLast) {
        av.copyBtn.setOnClickListener(v -> Ui.copy(a, "reply", m.content));
        av.retryBtn.setVisibility(isLast ? View.VISIBLE : View.GONE);
        av.retryBtn.setOnClickListener(v -> regenerate());
        av.speakBtn.setVisibility(m.content.isEmpty() ? View.GONE : View.VISIBLE);
        av.speakBtn.setOnClickListener(v -> a.speak(m.content));
        av.shareBtn.setVisibility(m.content.isEmpty() ? View.GONE : View.VISIBLE);
        av.shareBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, m.content);
            a.startActivity(Intent.createChooser(i, "Share response"));
        });
        av.setFeedback(m.feedback == 1 ? 1 : m.feedback < 0 ? -1 : 0);
        av.upBtn.setOnClickListener(v -> {
            m.feedback = m.feedback == 1 ? 0 : 1;
            av.setFeedback(m.feedback);
            saveAsync();
        });
        av.downBtn.setOnClickListener(v -> feedbackSheet(av, m));
        av.stats.setOnClickListener(v -> {
            if (m.stats.isEmpty()) return;
            Ui.dialog(a).setTitle("Reply details")
                    .setMessage((m.model.isEmpty() ? "" : "Model: " + m.model + "\n") + m.stats.replace(" · ", "\n"))
                    .setPositiveButton("OK", null).show();
        });
    }

    private static String shortStats(Conversation.Message m) {
        if (m.stats.isEmpty()) return "";
        // stats = Timings.summary(): "♻ 210 cached · prompt 26 tok @ 80 t/s · reply 64 tok @ 12.3 t/s"
        java.util.regex.Matcher mm = java.util.regex.Pattern.compile("reply \\d+ tok @ ([0-9.]+) t/s").matcher(m.stats);
        String s = mm.find() ? mm.group(1) + " tok/s" : "";
        java.util.regex.Matcher cm = java.util.regex.Pattern.compile("♻ (\\d+) cached").matcher(m.stats);
        if (cm.find()) s += (s.isEmpty() ? "" : " · ") + "♻ " + cm.group(1);
        if (m.stats.contains("stopped")) s += " · stopped";
        return s;
    }

    // =========================================================================================
    // Composer attachments
    // =========================================================================================

    /** Files picked or shared into the app. */
    public void attachUris(List<Uri> uris) {
        for (Uri u : uris) attachUri(u, null);
    }

    private void attachUri(Uri uri, String password) {
        Pending p = new Pending();
        p.name = FileIngest.meta(a, uri).name;
        pending.add(p);
        renderChips();
        EngineManager e = a.engine();
        boolean vision = e.vision(), audio = e.audio();
        a.bg().execute(() -> {
            try {
                List<Attachment> atts = FileIngest.ingest(a, uri, vision, audio, password);
                a.ui(() -> {
                    int idx = pending.indexOf(p);
                    pending.remove(p);
                    for (int i = 0; i < atts.size(); i++) {
                        Pending q = new Pending();
                        q.name = atts.get(i).name;
                        q.att = atts.get(i);
                        pending.add(Math.max(0, Math.min(pending.size(), idx + i)), q);
                    }
                    renderChips();
                    if (atts.size() > 1) Ui.toast(a, "Scanned PDF: sending " + atts.size() + " pages as images");
                });
            } catch (PdfText.PasswordRequiredException pe) {
                a.ui(() -> {
                    pending.remove(p);
                    renderChips();
                    askPdfPassword(uri, p.name);
                });
            } catch (FileIngest.NeedsModelException ne) {
                a.ui(() -> {
                    pending.remove(p);
                    renderChips();
                    Ui.dialog(a).setTitle(ne.needs.equals("vision") ? "Needs a vision model" : "Needs an audio model")
                            .setMessage(ne.getMessage())
                            .setPositiveButton("Get one", (dd, w) -> a.showModels())
                            .setNeutralButton("Which models read what?", (dd, w) -> a.showGuide())
                            .setNegativeButton("Cancel", null).show();
                });
            } catch (Exception ex) {
                a.ui(() -> {
                    pending.remove(p);
                    renderChips();
                    Ui.dialog(a).setTitle("Can't read " + p.name).setMessage(String.valueOf(ex.getMessage()))
                            .setPositiveButton("OK", null).show();
                });
            }
        });
    }

    private void askPdfPassword(Uri uri, String name) {
        EditText et = Ui.input(a, "Password", false);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        LinearLayout box = Ui.vbox(a);
        box.setPadding(dp(22), dp(8), dp(22), 0);
        box.addView(et);
        TextView hint = Ui.text(a, "The password is used once to read the text and is not saved.", 12, Ui.DIM, false);
        hint.setPadding(0, dp(8), 0, 0);
        box.addView(hint);
        Ui.dialog(a).setTitle("\"" + name + "\" is password protected")
                .setView(box)
                .setPositiveButton("Open", (d, w) -> attachUri(uri, et.getText().toString()))
                .setNegativeButton("Cancel", null).show();
    }

    private void renderChips() {
        if (chipsRow == null) return;
        chipsRow.removeAllViews();
        for (Pending p : pending) {
            View chip;
            ImageView remove = MessageViews.Assistant.smallIcon(a, R.drawable.ic_close, "Remove");
            remove.setOnClickListener(v -> {
                pending.remove(p);
                renderChips();
            });
            if (p.att == null) {
                LinearLayout c = Ui.hbox(a);
                c.setBackground(Ui.round(a, Ui.SURFACE2, 14, 0));
                c.setPadding(dp(12), dp(10), dp(12), dp(10));
                c.addView(Ui.spinner(a, 16));
                TextView t = Ui.oneLine(Ui.text(a, "  Reading " + p.name + "…", 13, Ui.DIM, false));
                t.setMaxWidth(dp(200));
                c.addView(t);
                chip = c;
            } else if (p.att.kind == Attachment.Kind.IMAGE && p.att.pendingBytes != null) {
                FrameLayout f = new FrameLayout(a);
                ImageView th = MessageViews.thumbnail(a, p.att.pendingBytes, 64);
                f.addView(th, new FrameLayout.LayoutParams(dp(64), dp(64)));
                remove.setBackground(Ui.round(a, 0xAA000000, 12, 0));
                remove.setImageTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
                int q = dp(4);
                remove.setPadding(q, q, q, q);
                f.addView(remove, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END));
                chip = f;
            } else {
                LinearLayout card = MessageViews.fileCard(a, p.att, remove);
                card.setBackground(Ui.round(a, Ui.SURFACE2, 14, 0));
                card.getChildAt(0).setBackground(Ui.round(a, Ui.SURFACE, 10, 0));
                chip = card;
                chip.setLayoutParams(new LinearLayout.LayoutParams(dp(230), ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            LinearLayout.LayoutParams lp = chip.getLayoutParams() instanceof LinearLayout.LayoutParams
                    ? (LinearLayout.LayoutParams) chip.getLayoutParams()
                    : new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            p.chip = chip;
            chipsRow.addView(chip, lp);
        }
        chipsScroll.setVisibility(pending.isEmpty() ? View.GONE : View.VISIBLE);
        updateSend();
    }

    // =========================================================================================
    // Sending
    // =========================================================================================

    private void onSend() {
        if (generating) {
            stopGenerating();
            return;
        }
        String text = input.getText().toString().trim();
        if (text.isEmpty() && pending.isEmpty()) return;
        for (Pending p : pending) {
            if (p.att == null) {
                Ui.toast(a, "Still reading " + p.name + "…");
                return;
            }
        }
        EngineManager e = a.engine();
        if (e.state() != EngineManager.State.READY || e.client() == null) {
            if (e.state() == EngineManager.State.LOADING) Ui.toast(a, "The model is still loading…");
            else showModelSheet();
            return;
        }
        // A huge paste becomes an attachment so it can be read in parts if needed.
        List<Attachment> atts = new ArrayList<>();
        for (Pending p : pending) atts.add(p.att);
        ChatSession.Options o = options();
        if (MemoryPlanner.estimateTokens(text) > Math.max(1200, ChatSession.budget(o) / 2)) {
            atts.add(FileIngest.pasted(text));
            text = "";
        }
        for (Attachment at : atts) {
            if (at.kind == Attachment.Kind.IMAGE && !o.vision) {
                Ui.toast(a, "This model can't see images. Remove the image or load a vision model.");
                return;
            }
            if (at.kind == Attachment.Kind.AUDIO && !o.audio) {
                Ui.toast(a, "This model can't hear audio. Remove the audio or load an audio model.");
                return;
            }
        }

        if (conv == null) conv = store.create();
        if (conv.messages.isEmpty()) { // remove the welcome view
            list.removeAllViews();
            list.setGravity(Gravity.TOP);
        }
        conv.preset = a.prefs().preset().id;
        conv.model = modelLabel();
        Conversation.Message um = new Conversation.Message("user", text);
        um.attachments.addAll(atts);
        conv.messages.add(um);
        list.addView(userView(um));
        input.setText("");
        pending.clear();
        renderChips();
        refreshRetryButtons();
        scrollToBottom(true);

        ChatSession s = new ChatSession(store, e.client());
        ChatSession.Plan plan = s.plan(conv, o);
        if (!plan.fits && plan.biggest != null) {
            askLongMode(plan, o, s);
        } else {
            run(s, o, ChatSession.LongMode.FULL);
        }
    }

    private void askLongMode(ChatSession.Plan plan, ChatSession.Options o, ChatSession s) {
        Attachment big = plan.biggest;
        String msg = "\"" + big.name + "\" is about " + Attachment.compactTokens(big.tokens) + " tokens. The loaded model can take about "
                + Attachment.compactTokens(plan.budget) + " tokens at once (context " + o.ctx + ").\n\n"
                + "• Read in parts — the model reads about " + plan.parts + " parts one by one, keeps notes, then answers. Slower, but uses the whole file.\n\n"
                + "• First part only — fast, but only the beginning is used.";
        int bigger = a.engine().planContext(a.engine().modelFile(), a.engine().modelInfo(), Preset.SUMMARIZE);
        if (bigger > o.ctx) msg += "\n\nTip: the 📄 Summarize use case gives this model a " + bigger + "-token context.";
        Ui.dialog(a).setTitle("This file is long")
                .setMessage(msg)
                .setPositiveButton("Read in parts", (d, w) -> run(s, o, ChatSession.LongMode.PARTS))
                .setNeutralButton("First part only", (d, w) -> run(s, o, ChatSession.LongMode.FIRST_PART))
                .setNegativeButton("Cancel", (d, w) -> undoLastUserMessage())
                .setOnCancelListener(d -> undoLastUserMessage())
                .show();
    }

    private void undoLastUserMessage() {
        if (conv == null || conv.messages.isEmpty()) return;
        Conversation.Message m = conv.messages.remove(conv.messages.size() - 1);
        for (Attachment at : m.attachments) {
            Pending p = new Pending();
            p.name = at.name;
            p.att = at;
            pending.add(p);
        }
        renderChips();
        renderAll();
        input.setText(m.content);
    }

    private ChatSession.Options options() {
        EngineManager e = a.engine();
        Preset p = a.prefs().preset();
        ChatSession.Options o = new ChatSession.Options();
        o.systemPrompt = a.prefs().effectiveSystemPrompt(p);
        o.ctx = Math.max(512, e.ctx());
        o.maxTokens = Math.min(p.maxTokens, Math.max(64, o.ctx / 2));
        o.temperature = p.temperature;
        o.topP = p.topP;
        o.topK = p.topK;
        o.minP = p.minP;
        o.repeatPenalty = p.repeatPenalty;
        GgufInfo gi = e.modelInfo();
        if (a.prefs().smartThinking() && gi != null && gi.supportsThinking()) o.enableThinking = p == Preset.REASON;
        o.vision = e.vision();
        o.audio = e.audio();
        return o;
    }

    private void run(ChatSession s, ChatSession.Options o, ChatSession.LongMode mode) {
        MessageViews.Assistant av = new MessageViews.Assistant(a);
        av.setModelName(modelLabel());
        av.onRendered = () -> scrollToBottom(false);
        list.addView(av.root);
        av.retryBtn.setVisibility(View.GONE);
        scrollToBottom(true);
        session = s;
        generating = true;
        updateSend();
        final Conversation c = conv;
        final Preset preset = a.prefs().preset();
        final String sys = o.systemPrompt;
        final String model = modelLabel();
        ChatSession.Listener l = new ChatSession.Listener() {
            public void onStage(String text, int step, int steps) { av.stage(text, step, steps); }
            public void onPromptProgress(int processed, int total, int cached) { av.promptProgress(processed, total, cached); }
            public void onReasoning(String d) { av.appendReasoning(d); }
            public void onContent(String d) { av.appendContent(d); }
        };
        a.bg().execute(() -> {
            LlamaClient.Result r = null;
            Exception err = null;
            try {
                r = s.run(c, o, mode, l);
            } catch (Exception ex) {
                err = ex;
            }
            final LlamaClient.Result fr = r;
            final Exception fe = err;
            Conversation.Message am = new Conversation.Message("assistant", fr == null ? "" : fr.content.toString().trim());
            am.model = model;
            if (fr != null) {
                am.reasoning = fr.reasoning.toString().trim();
                am.thinkMs = av.thinkMs;
                am.stats = fr.timings != null ? fr.timings.summary() : "";
                if (fr.cancelled) am.stats += " · stopped";
                else if ("length".equals(fr.finishReason)) am.stats += " · hit max length";
            }
            if (fe != null) am.error = friendlyError(fe);
            c.messages.add(am);
            try {
                store.save(c);
            } catch (Exception ignored) {
            }
            a.ui(() -> {
                if (session == s) {
                    generating = false;
                    session = null;
                    updateSend();
                }
                if (conv != c) return; // user switched chats meanwhile
                av.finish(am.content, am.reasoning, am.thinkMs, shortStats(am));
                if (!am.error.isEmpty()) av.showError(am.error);
                wireActions(av, am, true);
                lastAv = av;
                a.refreshDrawer();
                if (fe == null && fr != null && !fr.cancelled && a.prefs().snapshots()) a.engine().maybeSaveSnapshot(preset, sys);
            });
        });
    }

    private String friendlyError(Exception e) {
        String m = e.getMessage() == null ? e.toString() : e.getMessage();
        if (m.contains("exceed") && m.contains("context")) {
            return "The message is too long for the model's memory (context " + a.engine().ctx() + "). Try the 📄 Summarize use case, a bigger context in Settings, or attach the text as a file so it can be read in parts.";
        }
        if (m.contains("image input is not supported")) return "This model can't see images. Load a vision model.";
        if (m.contains("audio input is not supported")) return "This model can't hear audio. Load an audio model.";
        if (a.engine().state() != EngineManager.State.READY) return m + "\n" + a.engine().message();
        return m;
    }

    /** Only the newest reply keeps its regenerate button. */
    private void refreshRetryButtons() {
        if (lastAv == null || conv == null) return;
        Conversation.Message last = conv.messages.isEmpty() ? null : conv.messages.get(conv.messages.size() - 1);
        boolean lastIsAssistant = last != null && "assistant".equals(last.role);
        if (!lastIsAssistant || lastAv.root.getParent() == null) lastAv.retryBtn.setVisibility(View.GONE);
    }

    private void regenerate() {
        if (generating || conv == null || conv.messages.isEmpty()) return;
        Conversation.Message last = conv.messages.get(conv.messages.size() - 1);
        if (!"assistant".equals(last.role)) return;
        conv.messages.remove(conv.messages.size() - 1);
        list.removeViewAt(list.getChildCount() - 1);
        EngineManager e = a.engine();
        if (e.state() != EngineManager.State.READY || e.client() == null) {
            Ui.toast(a, "Load a model first");
            renderAll();
            return;
        }
        run(new ChatSession(store, e.client()), options(), ChatSession.LongMode.FULL);
    }

    public void stopGenerating() {
        ChatSession s = session;
        if (s != null) s.cancel();
    }

    private void saveAsync() {
        final Conversation c = conv;
        if (c == null) return;
        a.bg().execute(() -> {
            try {
                if (c.messages.isEmpty()) store.delete(c.id);
                else store.save(c);
            } catch (Exception ignored) {
            }
            a.ui(a::refreshDrawer);
        });
    }

    private void scrollToBottom(boolean force) {
        if (scroll == null) return;
        boolean near = scroll.getScrollY() + scroll.getHeight() >= list.getHeight() - dp(200);
        if (force || near) scroll.post(() -> scroll.scrollTo(0, list.getHeight()));
    }

    private void updateScrollDown() {
        if (conv == null || conv.messages.isEmpty()) {
            scrollDown.setVisibility(View.GONE);
            return;
        }
        boolean far = scroll.getScrollY() + scroll.getHeight() < list.getHeight() - dp(300);
        scrollDown.setVisibility(far ? View.VISIBLE : View.GONE);
    }

    // =========================================================================================
    // Sheets: model, use case, attach
    // =========================================================================================

    public void showModelSheet() {
        a.bg().execute(() -> {
            List<File> files = a.store().localModels();
            List<Object[]> rows = new ArrayList<>();
            for (File f : files) {
                GgufInfo gi = null;
                try {
                    gi = a.store().info(f);
                } catch (Exception ignored) {
                }
                if (gi != null && gi.isMmproj()) continue;
                rows.add(new Object[]{f, gi, a.store().caps(f)});
            }
            a.ui(() -> buildModelSheet(rows));
        });
    }

    private void buildModelSheet(List<Object[]> rows) {
        LinearLayout v = Ui.vbox(a);
        Dialog[] d = new Dialog[1];
        v.addView(Ui.sheetTitle(a, "Models on this phone"));
        EngineManager e = a.engine();
        if (rows.isEmpty()) {
            TextView t = Ui.text(a, "No models yet. Download one (about 0.4–2.5 GB) or import a .gguf file.", 14, Ui.DIM, false);
            t.setPadding(dp(20), 0, dp(20), dp(12));
            v.addView(t);
        }
        for (Object[] r : rows) {
            File f = (File) r[0];
            GgufInfo gi = (GgufInfo) r[1];
            ModelStore.Caps caps = (ModelStore.Caps) r[2];
            boolean loaded = f.equals(e.modelFile()) && e.state() != EngineManager.State.STOPPED;
            String name = gi != null ? gi.displayName(f.getName()) : f.getName();
            String sub = MemoryPlanner.human(f.length() + caps.adapterSize) + (gi != null ? " · " + gi.quantName() : "") + "  ·  " + caps.icons()
                    + (loaded ? "  ·  " + e.state().name().toLowerCase(Locale.US) : "");
            ImageView check = loaded ? Ui.icon(a, R.drawable.ic_check, Ui.ACCENT, 22) : null;
            LinearLayout row = Ui.sheetRow(a, R.drawable.ic_models, name.replace(".gguf", ""), sub, true, check);
            row.setOnClickListener(x -> {
                d[0].dismiss();
                if (loaded && e.state() == EngineManager.State.READY) return;
                a.loadModel(f);
            });
            v.addView(row);
        }
        v.addView(Ui.divider(a));
        LinearLayout manage = Ui.sheetRow(a, R.drawable.ic_plus, "Get more models", "Recommended list, Hugging Face search, import", true, null);
        manage.setOnClickListener(x -> {
            d[0].dismiss();
            a.showModels();
        });
        v.addView(manage);
        if (e.modelFile() != null && e.state() != EngineManager.State.STOPPED) {
            LinearLayout unload = Ui.sheetRow(a, R.drawable.ic_close, "Unload model", "Frees the RAM it uses", true, null);
            unload.setOnClickListener(x -> {
                d[0].dismiss();
                e.stop();
            });
            v.addView(unload);
        }
        d[0] = Ui.sheet(a, v);
    }

    private void showPresetSheet() {
        LinearLayout v = Ui.vbox(a);
        Dialog[] d = new Dialog[1];
        v.addView(Ui.sheetTitle(a, "Use case"));
        Preset cur = a.prefs().preset();
        for (Preset p : Preset.values()) {
            ImageView check = p == cur ? Ui.icon(a, R.drawable.ic_check, Ui.ACCENT, 22) : null;
            LinearLayout row = Ui.sheetRow(a, 0, p.title, p.description + " · " + (p.ctx / 1024) + "K context", true, check);
            row.setOnClickListener(x -> {
                d[0].dismiss();
                setPreset(p, true);
            });
            v.addView(row);
        }
        v.addView(Ui.divider(a));
        LinearLayout edit = Ui.sheetRow(a, R.drawable.ic_edit, "Edit instructions for " + cur.title, "The system prompt for this use case", true, null);
        edit.setOnClickListener(x -> {
            d[0].dismiss();
            editSystemPrompt();
        });
        v.addView(edit);
        d[0] = Ui.sheet(a, v);
    }

    private void setPreset(Preset p, boolean announce) {
        a.prefs().preset(p);
        updatePresetLabel();
        EngineManager e = a.engine();
        if (e.needsReload(p)) {
            int want = e.planContext(e.modelFile(), e.modelInfo(), p);
            Ui.dialog(a).setTitle(p.title)
                    .setMessage(p.description + "\n\nThis use case works best with a " + want
                            + "-token context (now " + e.ctx() + "). Reload the model? It takes a few seconds.")
                    .setPositiveButton("Reload", (dd, w) -> e.load(e.modelFile(), e.modelInfo(), p))
                    .setNegativeButton("Keep current", null).show();
        } else if (announce) {
            Ui.toast(a, p.title + " — " + p.description);
        }
    }

    private void editSystemPrompt() {
        Preset p = a.prefs().preset();
        EditText et = Ui.input(a, "Instructions", true);
        et.setText(a.prefs().systemPrompt(p));
        et.setMaxLines(12);
        LinearLayout box = Ui.vbox(a);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        TextView hint = Ui.text(a, "Long instructions are fine: they are processed once, kept in the cache and saved as a prompt snapshot.", 12, Ui.DIM, false);
        hint.setPadding(0, dp(8), 0, 0);
        box.addView(hint);
        Ui.dialog(a).setTitle("Instructions · " + p.title)
                .setView(box)
                .setPositiveButton("Save", (d, w) -> a.prefs().systemPrompt(p, et.getText().toString().trim()))
                .setNeutralButton("Reset", (d, w) -> a.prefs().systemPrompt(p, p.defaultSystemPrompt))
                .setNegativeButton("Cancel", null).show();
    }

    private void showAttachSheet() {
        EngineManager e = a.engine();
        boolean ready = e.state() == EngineManager.State.READY;
        boolean v = e.vision(), au = e.audio();
        LinearLayout box = Ui.vbox(a);
        Dialog[] d = new Dialog[1];
        box.addView(Ui.sheetTitle(a, "Add to message"));
        LinearLayout files = Ui.sheetRow(a, R.drawable.ic_file, "Files & documents", "PDF, Word, PowerPoint, Excel, CSV, text, code — every model", true, null);
        files.setOnClickListener(x -> {
            d[0].dismiss();
            a.pickAttachments(MainActivity.ATTACH_DOCS);
        });
        box.addView(files);
        LinearLayout photos = Ui.sheetRow(a, R.drawable.ic_image, "Photos",
                v ? "Images the model will look at" : "Needs a vision model (Qwen3-VL, LFM2-VL, SmolVLM, Gemma)", v, null);
        photos.setOnClickListener(x -> {
            d[0].dismiss();
            a.pickAttachments(MainActivity.ATTACH_PHOTOS);
        });
        box.addView(photos);
        if (Build.VERSION.SDK_INT >= 29) {
            LinearLayout cam = Ui.sheetRow(a, R.drawable.ic_camera, "Camera",
                    v ? "Take a photo for the model" : "Needs a vision model", v, null);
            cam.setOnClickListener(x -> {
                d[0].dismiss();
                a.takePhoto();
            });
            box.addView(cam);
        }
        LinearLayout audio = Ui.sheetRow(a, R.drawable.ic_audio, "Audio file",
                au ? "WAV, MP3 or FLAC" : "Needs an audio model (Ultravox 0.5)", au, null);
        audio.setOnClickListener(x -> {
            d[0].dismiss();
            a.pickAttachments(MainActivity.ATTACH_AUDIO);
        });
        box.addView(audio);
        box.addView(Ui.divider(a));
        String reads = ready ? "This model reads: " + capsText(e) : "No model loaded. Documents can be added now; images and audio need a model that supports them.";
        LinearLayout guide = Ui.sheetRow(a, R.drawable.ic_info, reads, "See which models read which files", true, null);
        guide.setOnClickListener(x -> {
            d[0].dismiss();
            a.showGuide();
        });
        box.addView(guide);
        d[0] = Ui.sheet(a, box);
    }

    // =========================================================================================
    // Feedback + report (Google Play AI-generated content policy: in-app flagging)
    // =========================================================================================

    private void feedbackSheet(MessageViews.Assistant av, Conversation.Message m) {
        LinearLayout v = Ui.vbox(a);
        Dialog[] d = new Dialog[1];
        v.addView(Ui.sheetTitle(a, "What was wrong with this response?"));
        String[][] reasons = {
                {"Offensive or harmful", "Hate, harassment, violence, sexual content, dangerous advice"},
                {"Not true or misleading", "Wrong facts or made-up information"},
                {"Not helpful", "Ignored the question, too long, wrong format"}};
        for (String[] r : reasons) {
            LinearLayout row = Ui.sheetRow(a, r[0].startsWith("Offensive") ? R.drawable.ic_flag : R.drawable.ic_thumb_down, r[0], r[1], true, null);
            row.setOnClickListener(x -> {
                d[0].dismiss();
                submitFeedback(av, m, r[0]);
            });
            v.addView(row);
        }
        d[0] = Ui.sheet(a, v);
    }

    private void submitFeedback(MessageViews.Assistant av, Conversation.Message m, String reason) {
        boolean offensive = reason.startsWith("Offensive");
        m.feedback = offensive ? -2 : -1;
        av.setFeedback(-1);
        if (offensive) av.setHidden(true, null);
        saveAsync();
        final Conversation c = conv;
        a.bg().execute(() -> {
            try {
                org.json.JSONObject rep = new org.json.JSONObject()
                        .put("time", System.currentTimeMillis())
                        .put("reason", reason)
                        .put("model", m.model)
                        .put("chat", c == null ? "" : c.id)
                        .put("response", m.content);
                java.io.File f = new java.io.File(a.getFilesDir(), "reports.jsonl");
                try (java.io.FileWriter w = new java.io.FileWriter(f, true)) {
                    w.write(rep.toString() + "\n");
                }
            } catch (Exception ignored) {
            }
        });
        Ui.dialog(a).setTitle(offensive ? "Response reported" : "Thanks for the feedback")
                .setMessage((offensive ? "The response is now hidden in this chat. " : "")
                        + "You can also send this report to the developer so the app's safety rules can be improved. "
                        + "Nothing is sent unless you choose to.")
                .setPositiveButton("Send to developer", (dd, w) -> sendReport(m, reason))
                .setNegativeButton("Done", null).show();
    }

    private void sendReport(Conversation.Message m, String reason) {
        String body = "Reason: " + reason + "\nModel: " + m.model + "\nApp: " + Brand.NAME + "\n\nResponse:\n"
                + (m.content.length() > 3000 ? m.content.substring(0, 3000) + "…" : m.content);
        try {
            Intent i;
            if (!Brand.SUPPORT_EMAIL.isEmpty()) {
                i = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + Brand.SUPPORT_EMAIL));
                i.putExtra(Intent.EXTRA_SUBJECT, Brand.NAME + " response report: " + reason);
                i.putExtra(Intent.EXTRA_TEXT, body);
            } else {
                i = new Intent(Intent.ACTION_VIEW, Uri.parse(Brand.ISSUES_URL + "?title="
                        + Uri.encode("Response report: " + reason) + "&body=" + Uri.encode(body)));
            }
            a.startActivity(i);
        } catch (Exception e) {
            Ui.copy(a, "report", body);
            Ui.toast(a, "No mail app found. The report was copied.");
        }
    }

    public boolean isGenerating() {
        return generating;
    }

    public Intent shareIntent() {
        if (conv == null) return null;
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_SUBJECT, conv.title);
        i.putExtra(Intent.EXTRA_TEXT, conv.toMarkdown());
        return Intent.createChooser(i, "Share chat");
    }
}
