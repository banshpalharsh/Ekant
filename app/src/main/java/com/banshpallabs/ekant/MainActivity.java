package com.banshpallabs.ekant;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.banshpallabs.ekant.core.GgufInfo;
import com.banshpallabs.ekant.core.MemoryPlanner;
import com.banshpallabs.ekant.core.chat.ChatStore;
import com.banshpallabs.ekant.ui.ChatDrawer;
import com.banshpallabs.ekant.ui.ChatScreen;
import com.banshpallabs.ekant.ui.DeviceScreen;
import com.banshpallabs.ekant.ui.GuideScreen;
import com.banshpallabs.ekant.ui.Markdown;
import com.banshpallabs.ekant.ui.ModelsScreen;
import com.banshpallabs.ekant.ui.Screen;
import com.banshpallabs.ekant.ui.Ui;

public class MainActivity extends Activity implements EngineManager.Listener {
    public static final int REQ_IMPORT = 41, REQ_ATTACH = 42, REQ_CAMERA = 43, REQ_VOICE = 44;
    public static final int ATTACH_DOCS = 0, ATTACH_PHOTOS = 1, ATTACH_AUDIO = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newCachedThreadPool();
    private EngineManager engine;
    private ModelStore store;
    private ChatStore chats;
    private Prefs prefs;
    private FrameLayout content;
    private ChatDrawer drawer;
    private ChatScreen chat;
    private ModelsScreen models;
    private DeviceScreen settings;
    private GuideScreen guide;
    private Screen current;
    private Uri cameraUri;

    public EngineManager engine() { return engine; }
    public ModelStore store() { return store; }
    public ChatStore chats() { return chats; }
    public Prefs prefs() { return prefs; }
    public ExecutorService bg() { return bg; }
    public ChatScreen chatScreen() { return chat; }
    public Ads ads() { return ads; }
    public Handler handler() { return handler; }

    /** A reply is being written: no full-screen ad may interrupt it. */
    public boolean busy() { return chat != null && chat.isGenerating(); }

    private Ads ads;

    public void ui(Runnable r) {
        handler.post(() -> {
            if (!isFinishing() && !isDestroyed()) r.run();
        });
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        prefs = new Prefs(this);
        Ui.applyTheme(this, prefs.theme(), prefs.accent());
        setTheme(Ui.dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
        super.onCreate(savedInstanceState);
        Markdown.density = getResources().getDisplayMetrics().density;
        engine = EngineManager.get(this);
        store = new ModelStore(this);
        chats = new ChatStore(new File(getFilesDir(), "chats"));

        FrameLayout root = new FrameLayout(this);
        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);
        // After setContentView: the window's decor view must exist before its insets controller is
        // used (Android 11-14 throw a NullPointerException otherwise).
        setupWindow();
        getWindow().getDecorView().setBackground(new com.banshpallabs.ekant.ui.GlowBackground());
        applyInsets(root);

        ads = new Ads(this);
        chat = new ChatScreen(this);
        models = new ModelsScreen(this);
        settings = new DeviceScreen(this);
        guide = new GuideScreen(this);
        drawer = new ChatDrawer(this, root);
        show(chat);

        String reopen = savedInstanceState == null ? null : savedInstanceState.getString("chat");
        if (reopen != null) chat.openChat(reopen);
        String screen = savedInstanceState == null ? null : savedInstanceState.getString("screen");
        if ("settings".equals(screen)) showSettings();
        else if ("models".equals(screen)) showModels();
        else if ("guide".equals(screen)) showGuide();
        if (savedInstanceState == null && store.localModels().isEmpty()) showModels();
        maybeAutoLoad();
        handleShare(getIntent());
        updateBack();
        ads.start(savedInstanceState == null);
    }

    // ---- ads hooks -----------------------------------------------------------------------------

    @Override
    protected void onStart() {
        super.onStart();
        if (ads != null) ads.onStart();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (ads != null) ads.onStop();
    }

    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        if (ads != null && ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) ads.onUserTouch();
        return super.dispatchTouchEvent(ev);
    }

    /** Every startActivity / startActivityForResult goes through here: coming back from our own
     *  file picker, camera, voice typing or share sheet must not count as "returning to the app". */
    @Override
    public void startActivityForResult(Intent intent, int requestCode, Bundle options) {
        if (ads != null) ads.onExternalActivity();
        super.startActivityForResult(intent, requestCode, options);
    }

    /** New chat from the top bar or the drawer. Finishing a real chat is the one interstitial slot. */
    public void newChatByUser() {
        boolean finishedOne = chat.conversation() != null && chat.conversation().messages.size() >= 2
                && !chat.isGenerating();
        showChat();
        chat.newChat();
        if (finishedOne && ads != null) ads.onChatFinished();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (chat.conversation() != null) out.putString("chat", chat.conversation().id);
        out.putString("screen", current == settings ? "settings" : current == models ? "models" : current == guide ? "guide" : "chat");
    }

    @Override
    protected void onResume() {
        super.onResume();
        engine.addListener(this);
        if (current != null) current.onShow();
        if (ads != null) ads.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        engine.removeListener(this);
        if (current != null) current.onHide();
        if (ads != null) ads.onPause();
    }

    @Override
    protected void onDestroy() {
        if (ads != null) ads.onDestroy();
        super.onDestroy();
        bg.shutdown();
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
    }

    // ---- voice typing + read aloud (both on-device when the phone has offline voices) -----------

    private android.speech.tts.TextToSpeech tts;
    private boolean ttsReady;
    private String speaking;

    /** Reads a reply aloud with Android's text-to-speech. Tap again to stop. */
    public void speak(String markdown) {
        if (tts != null && speaking != null && speaking.equals(markdown) && tts.isSpeaking()) {
            tts.stop();
            speaking = null;
            return;
        }
        String text = markdown.replaceAll("(?s)```.*?```", " (code block) ")
                .replaceAll("[*_`#>|]", "").replaceAll("\\[([^\\]]+)\\]\\([^)]+\\)", "$1");
        speaking = markdown;
        if (tts == null) {
            tts = new android.speech.tts.TextToSpeech(this, status -> {
                ttsReady = status == android.speech.tts.TextToSpeech.SUCCESS;
                if (ttsReady) speakNow(text);
                else ui(() -> Ui.toast(this, "Text-to-speech is not available on this phone"));
            });
        } else if (ttsReady) {
            speakNow(text);
        }
    }

    private void speakNow(String text) {
        tts.stop();
        int max = android.speech.tts.TextToSpeech.getMaxSpeechInputLength() - 10;
        int i = 0;
        while (i < text.length()) {
            int end = Math.min(text.length(), i + max);
            tts.speak(text.substring(i, end), i == 0 ? android.speech.tts.TextToSpeech.QUEUE_FLUSH
                    : android.speech.tts.TextToSpeech.QUEUE_ADD, null, "ekant-" + i);
            i = end;
        }
    }

    /** Voice typing through the phone's speech recognizer (offline when its language pack is installed). */
    public void voiceInput() {
        Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Speak to " + Brand.NAME);
        try {
            startActivityForResult(i, REQ_VOICE);
        } catch (ActivityNotFoundException e) {
            Ui.toast(this, "No voice typing app found on this phone");
        }
    }

    // ---- navigation ----------------------------------------------------------------------------

    private void show(Screen s) {
        if (s == current) return;
        if (current != null) current.onHide();
        current = s;
        content.removeAllViews();
        View v = s.view();
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        if (s == chat || ads == null) {
            // never an ad on the chat screen
            content.addView(v, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            col.addView(ads.bannerSlot(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            content.addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        s.onShow();
        updateBack();
    }

    public void showChat() { show(chat); }
    public void showModels() { show(models); }
    public void showSettings() { show(settings); }
    public void showGuide() { show(guide); }

    public void openDrawer() { drawer.open(); }
    public void refreshDrawer() { if (drawer != null && drawer.isOpen()) drawer.refresh(); }

    // ---- back: Android 13+ predictive back (required behaviour when targeting Android 16) -------

    private android.window.OnBackInvokedCallback backCallback;
    private boolean backRegistered;

    /** Registers our back handler only while there is something to go back from (drawer open or
     *  not on the chat screen), so the system "back to home" animation works on the chat screen. */
    public void updateBack() {
        if (Build.VERSION.SDK_INT < 33 || drawer == null) return;
        boolean need = drawer.isOpen() || current != chat;
        if (backCallback == null) backCallback = this::handleBack;
        if (need && !backRegistered) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
            backRegistered = true;
        } else if (!need && backRegistered) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
            backRegistered = false;
        }
    }

    private boolean handleBack() {
        if (drawer.isOpen()) drawer.close();
        else if (current != chat) showChat();
        else return false;
        return true;
    }

    /** Android 8-12. */
    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!handleBack()) super.onBackPressed();
    }

    @Override
    public void onEngineState(EngineManager.State state, String message) {
        chat.onEngineState(state, message);
        models.onEngineState(state, message);
        settings.onEngineState(state, message);
    }

    /** Called by Settings after the theme changes. */
    public void applyThemeNow() {
        recreate();
    }

    // ---- models --------------------------------------------------------------------------------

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
            if (info.isMmproj()) {
                ui(() -> Ui.toast(this, "That file is an image/audio adapter, not a model. Attach it to a model in Models."));
                return;
            }
            ui(() -> {
                int ctx = engine.planContext(f, info, prefs.preset());
                long need = MemoryPlanner.need(engine.weightBytes(f), info, ctx, prefs.kvQuant());
                MemoryPlanner.Fit fit = MemoryPlanner.fit(need, engine.device().totalRam);
                Runnable go = () -> {
                    engine.load(f, info, prefs.preset());
                    showChat();
                };
                if (fit == MemoryPlanner.Fit.TOO_BIG) {
                    Ui.dialog(this)
                            .setTitle("Probably too big")
                            .setMessage("This model needs about " + MemoryPlanner.human(need) + " with a " + ctx
                                    + "-token context, and the phone has " + MemoryPlanner.human(engine.device().totalRam)
                                    + " RAM in total. Android may stop it, or it will be very slow. Load anyway?")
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

    // ---- attachments ---------------------------------------------------------------------------

    public void pickAttachments(int kind) {
        Intent i;
        if (kind == ATTACH_PHOTOS && Build.VERSION.SDK_INT >= 33) {
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 4);
        } else {
            i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            if (kind == ATTACH_PHOTOS) i.setType("image/*");
            else if (kind == ATTACH_AUDIO) {
                i.setType("audio/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/wav", "audio/x-wav", "audio/wave", "audio/mpeg", "audio/mp3", "audio/flac", "audio/x-flac"});
            } else i.setType("*/*");
        }
        try {
            startActivityForResult(i, REQ_ATTACH);
        } catch (ActivityNotFoundException e) {
            Ui.toast(this, "No file picker found on this phone");
        }
    }

    /** Camera photo into a MediaStore entry we own (no camera/storage permission needed). */
    public void takePhoto() {
        if (Build.VERSION.SDK_INT < 29) return;
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, "Ekant_" + System.currentTimeMillis() + ".jpg");
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Ekant");
            cameraUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (cameraUri == null) throw new IllegalStateException("no media entry");
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, REQ_CAMERA);
        } catch (Exception e) {
            if (cameraUri != null) getContentResolver().delete(cameraUri, null, null);
            cameraUri = null;
            Ui.toast(this, "Camera not available: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_IMPORT && resultCode == RESULT_OK && data != null && data.getData() != null) {
            showModels();
            models.importUri(data.getData());
        } else if (requestCode == REQ_ATTACH && resultCode == RESULT_OK && data != null) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            showChat();
            chat.attachUris(uris);
        } else if (requestCode == REQ_VOICE && resultCode == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) {
                showChat();
                chat.appendVoice(r.get(0));
            }
        } else if (requestCode == REQ_CAMERA) {
            final Uri u = cameraUri;
            cameraUri = null;
            if (u == null) return;
            if (resultCode == RESULT_OK) {
                showChat();
                List<Uri> one = new ArrayList<>();
                one.add(u);
                chat.attachUris(one);
                // the photo is copied into the chat; remove it from the gallery afterwards
                handler.postDelayed(() -> bg.execute(() -> {
                    try {
                        getContentResolver().delete(u, null, null);
                    } catch (Exception ignored) {
                    }
                }), 15000);
            } else {
                getContentResolver().delete(u, null, null);
            }
        }
    }

    // ---- shared into the app -------------------------------------------------------------------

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
        if (t.matches("[A-Za-z0-9][\\w.-]*/[\\w.-]+") && t.length() < 100) return t;
        return null;
    }

    @SuppressWarnings("deprecation")
    private void handleShare(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> uris = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            intent.setAction(Intent.ACTION_MAIN);
            if (uris != null && !uris.isEmpty()) {
                showChat();
                chat.attachUris(uris);
            }
            return;
        }
        if (!Intent.ACTION_SEND.equals(action)) return;
        intent.setAction(Intent.ACTION_MAIN); // handle once
        Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (stream != null) {
            showChat();
            List<Uri> one = new ArrayList<>();
            one.add(stream);
            chat.attachUris(one);
            return;
        }
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return;
        String repo = text.contains("huggingface.co") || text.contains("hf.co") ? repoFromShared(text) : null;
        if (repo != null) {
            showModels();
            models.openRepo(repo);
        } else {
            showChat();
            chat.view();
            chat.setComposerText(text);
        }
    }

    // ---- window --------------------------------------------------------------------------------

    @SuppressWarnings("deprecation")
    private void setupWindow() {
        Window w = getWindow();
        w.getDecorView(); // makes sure the decor view is installed
        w.setStatusBarColor(0x00000000);
        w.setNavigationBarColor(0x00000000);
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                c.setSystemBarsAppearance(Ui.dark ? 0 : light, light);
            }
        } else {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!Ui.dark) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            w.getDecorView().setSystemUiVisibility(flags);
        }
    }

    /** Edge-to-edge: pad for status bar, navigation bar, cutout and keyboard ourselves. */
    @SuppressWarnings("deprecation")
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
}
