package dev.banshpal.localmind;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import dev.banshpal.localmind.core.GgufInfo;
import dev.banshpal.localmind.core.MemoryPlanner;
import dev.banshpal.localmind.ui.ChatScreen;
import dev.banshpal.localmind.ui.DeviceScreen;
import dev.banshpal.localmind.ui.GuideScreen;
import dev.banshpal.localmind.ui.ModelsScreen;
import dev.banshpal.localmind.ui.Screen;
import dev.banshpal.localmind.ui.Ui;

public class MainActivity extends Activity implements EngineManager.Listener {
    public static final int REQ_IMPORT = 41;
    public static final int TAB_CHAT = 0, TAB_MODELS = 1, TAB_DEVICE = 2, TAB_GUIDE = 3;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newCachedThreadPool();
    private EngineManager engine;
    private ModelStore store;
    private Prefs prefs;
    private FrameLayout content;
    private TextView statusPill;
    private final TextView[] tabs = new TextView[4];
    private Screen[] screens;
    private int current = -1;

    public EngineManager engine() { return engine; }
    public ModelStore store() { return store; }
    public Prefs prefs() { return prefs; }
    public ExecutorService bg() { return bg; }

    public void ui(Runnable r) {
        handler.post(() -> {
            if (!isFinishing() && !isDestroyed()) r.run();
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        engine = EngineManager.get(this);
        store = new ModelStore(this);
        prefs = new Prefs(this);
        setupWindow();

        LinearLayout root = Ui.vbox(this);
        root.setBackgroundColor(Ui.BG);

        LinearLayout top = Ui.hbox(this);
        top.setPadding(dp(16), dp(10), dp(12), dp(8));
        TextView logo = Ui.text(this, "LocalMind", 21, Ui.TEXT, true);
        TextView sub = Ui.text(this, "  offline AI", 12, Ui.DIM, false);
        top.addView(logo);
        top.addView(sub, Ui.weight(1));
        statusPill = Ui.badge(this, "○ No model", Ui.DIM);
        statusPill.setOnClickListener(v -> showTab(engine.state() == EngineManager.State.ERROR ? TAB_DEVICE : TAB_MODELS));
        top.addView(statusPill);
        root.addView(top);

        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout nav = Ui.hbox(this);
        nav.setBackgroundColor(Ui.SURFACE);
        nav.setPadding(dp(6), dp(4), dp(6), dp(4));
        String[] labels = {"💬\nChat", "📦\nModels", "📱\nDevice", "📘\nGuide"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = Ui.text(this, labels[i], 12, Ui.DIM, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(6), 0, dp(6));
            t.setBackground(Ui.ripple(this, Ui.SURFACE, 12, 0));
            t.setOnClickListener(v -> showTab(idx));
            tabs[i] = t;
            nav.addView(t, Ui.weight(1));
        }
        root.addView(nav);
        setContentView(root);
        applyInsets(root);

        screens = new Screen[]{new ChatScreen(this), new ModelsScreen(this), new DeviceScreen(this), new GuideScreen(this)};
        showTab(store.localModels().isEmpty() ? TAB_MODELS : TAB_CHAT);
        maybeAutoLoad();
        handleShare(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShare(intent);
    }

    private static final java.util.regex.Pattern HF_URL = java.util.regex.Pattern.compile(
            "(?:huggingface\\.co|hf\\.co)/(?!api/|datasets/|spaces/|models\\?)([A-Za-z0-9][\\w.-]*/[\\w.-]+)");

    /** Repo id ("owner/name") from a shared Hugging Face link or plain text, or null. */
    static String repoFromShared(String text) {
        if (text == null) return null;
        java.util.regex.Matcher m = HF_URL.matcher(text);
        if (m.find()) return m.group(1).replaceAll("\\.git$", "");
        String t = text.trim();
        if (t.matches("[A-Za-z0-9][\\w.-]*/[\\w.-]+")) return t;
        return null;
    }

    private void handleShare(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        String repo = repoFromShared(intent.getStringExtra(Intent.EXTRA_TEXT));
        intent.setAction(Intent.ACTION_MAIN); // handle once
        if (repo == null) {
            Ui.toast(this, "Share a Hugging Face model page link (huggingface.co/owner/model)");
            return;
        }
        showTab(TAB_MODELS);
        ((ModelsScreen) screens[TAB_MODELS]).openRepo(repo);
    }

    @Override
    protected void onResume() {
        super.onResume();
        engine.addListener(this);
        if (current >= 0) screens[current].onShow();
    }

    @Override
    protected void onPause() {
        super.onPause();
        engine.removeListener(this);
        if (current >= 0) screens[current].onHide();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        bg.shutdown();
    }

    public void showTab(int idx) {
        if (idx == current) return;
        if (current >= 0) screens[current].onHide();
        current = idx;
        content.removeAllViews();
        View v = screens[idx].view();
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        content.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        for (int i = 0; i < tabs.length; i++) {
            tabs[i].setTextColor(i == idx ? Ui.TEXT : Ui.DIM);
            tabs[i].setBackground(Ui.ripple(this, i == idx ? Ui.SURFACE2 : Ui.SURFACE, 12, 0));
        }
        screens[idx].onShow();
    }

    @Override
    public void onEngineState(EngineManager.State state, String message) {
        switch (state) {
            case READY: setPill("● Ready", Ui.GOOD); break;
            case LOADING: setPill("● Loading", Ui.WARN); break;
            case ERROR: setPill("● Error", Ui.BAD); break;
            default: setPill("○ No model", Ui.DIM);
        }
        for (Screen s : screens) s.onEngineState(state, message);
    }

    private void setPill(String text, int color) {
        TextView fresh = Ui.badge(this, text, color);
        statusPill.setText(text);
        statusPill.setTextColor(color);
        statusPill.setBackground(fresh.getBackground());
    }

    /** Parse metadata, warn if it will not fit, then start the engine and open the chat. */
    public void loadModel(File f) {
        bg.execute(() -> {
            GgufInfo info;
            try {
                info = store.info(f);
            } catch (Exception e) {
                ui(() -> Ui.toast(this, "Cannot read model: " + e.getMessage()));
                return;
            }
            ui(() -> {
                int ctx = engine.planContext(f, info, prefs.preset());
                long need = MemoryPlanner.need(f.length(), info, ctx, prefs.kvQuant());
                MemoryPlanner.Fit fit = MemoryPlanner.fit(need, engine.device().totalRam);
                Runnable go = () -> {
                    engine.load(f, info, prefs.preset());
                    showTab(TAB_CHAT);
                };
                if (fit == MemoryPlanner.Fit.TOO_BIG) {
                    new AlertDialog.Builder(this)
                            .setTitle("Probably too big")
                            .setMessage("This model needs about " + MemoryPlanner.human(need) + " with a " + ctx
                                    + "-token context, and the phone has " + MemoryPlanner.human(engine.device().totalRam)
                                    + " RAM in total. Android may kill it or it will be very slow. Load anyway?")
                            .setPositiveButton("Load anyway", (d, w) -> go.run())
                            .setNegativeButton("Cancel", null)
                            .show();
                } else {
                    go.run();
                }
            });
        });
    }

    private void maybeAutoLoad() {
        if (engine.state() != EngineManager.State.STOPPED || !prefs.autoLoad()) return;
        String last = prefs.lastModel();
        if (last == null) return;
        File f = new File(last);
        if (!f.isFile()) return;
        bg.execute(() -> {
            try {
                GgufInfo info = store.info(f);
                ui(() -> {
                    if (engine.state() == EngineManager.State.STOPPED) engine.load(f, info, prefs.preset());
                });
            } catch (Exception ignored) {
            }
        });
    }

    public void pickGguf() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(i, REQ_IMPORT);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            showTab(TAB_MODELS);
            ((ModelsScreen) screens[TAB_MODELS]).importUri(data.getData());
        }
    }

    @Override
    public void onBackPressed() {
        if (current != TAB_CHAT) showTab(TAB_CHAT);
        else super.onBackPressed();
    }

    private void setupWindow() {
        Window w = getWindow();
        w.setStatusBarColor(0x00000000);
        w.setNavigationBarColor(Ui.SURFACE);
        w.getDecorView().setBackgroundColor(Ui.BG);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /** Edge-to-edge: pad for status bar, navigation bar, cutout and keyboard ourselves. */
    private void applyInsets(View root) {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int l, t, r, b;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets in = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                        | WindowInsets.Type.displayCutout());
                l = in.left; t = in.top; r = in.right; b = in.bottom;
            } else {
                l = insets.getSystemWindowInsetLeft();
                t = insets.getSystemWindowInsetTop();
                r = insets.getSystemWindowInsetRight();
                b = insets.getSystemWindowInsetBottom();
            }
            v.setPadding(l, t, r, b);
            return insets;
        });
        root.requestApplyInsets();
    }

    private int dp(float v) {
        return Ui.dp(this, v);
    }
}
