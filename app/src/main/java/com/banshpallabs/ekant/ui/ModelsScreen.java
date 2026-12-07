package com.banshpallabs.ekant.ui;

import android.app.AlertDialog;
import android.app.DownloadManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.banshpallabs.ekant.DeviceProfile;
import com.banshpallabs.ekant.EngineManager;
import com.banshpallabs.ekant.MainActivity;
import com.banshpallabs.ekant.ModelStore;
import com.banshpallabs.ekant.core.Catalog;
import com.banshpallabs.ekant.core.GgufInfo;
import com.banshpallabs.ekant.core.HfApi;
import com.banshpallabs.ekant.core.MemoryPlanner;

public final class ModelsScreen extends Screen {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout root;
    private LinearLayout searchResults;
    private EditText searchInput;
    private final List<Object[]> progressRows = new ArrayList<>(); // {fileName, ProgressBar, TextView}
    private boolean visible;

    private final Runnable poller = new Runnable() {
        @Override
        public void run() {
            if (!visible) return;
            boolean changed = false;
            for (Object[] row : progressRows) {
                String name = (String) row[0];
                ModelStore.Progress p = a.store().progress(name);
                if (p == null) {
                    changed = true;
                    continue;
                }
                ProgressBar bar = (ProgressBar) row[1];
                TextView status = (TextView) row[2];
                if (p.status == DownloadManager.STATUS_SUCCESSFUL) {
                    Ui.toast(a, "Downloaded " + name);
                    changed = true;
                } else if (p.status == DownloadManager.STATUS_FAILED) {
                    Ui.toast(a, name + ": " + p.error);
                    changed = true;
                } else {
                    bar.setProgress((int) (p.fraction() * 1000));
                    String s = MemoryPlanner.human(p.done) + " / " + (p.total > 0 ? MemoryPlanner.human(p.total) : "?");
                    if (p.status == DownloadManager.STATUS_PAUSED) s += " · paused (waiting for network)";
                    else if (p.status == DownloadManager.STATUS_PENDING) s += " · queued";
                    status.setText(s);
                }
            }
            if (changed) rebuild();
            handler.postDelayed(this, 1000);
        }
    };

    public ModelsScreen(MainActivity a) {
        super(a);
    }

    @Override
    protected View build() {
        LinearLayout col = Ui.vbox(a);
        col.addView(Ui.appBar(a, "Models", a::showChat));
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
        visible = true;
        if (built()) rebuild();
        handler.removeCallbacks(poller);
        handler.postDelayed(poller, 1000);
    }

    @Override
    public void onHide() {
        visible = false;
        handler.removeCallbacks(poller);
    }

    @Override
    public void onEngineState(EngineManager.State state, String message) {
        if (built() && visible && state != EngineManager.State.LOADING) rebuild();
    }

    private void rebuild() {
        root.removeAllViews();
        progressRows.clear();
        DeviceProfile d = a.engine().device();

        LinearLayout banner = Ui.card(a);
        banner.addView(Ui.text(a, MemoryPlanner.human(d.totalRam) + " RAM · " + d.recommendedThreads
                + " fast cores · " + d.kernelTier(), 13.5f, Ui.TEXT, true));
        TextView rec = Ui.text(a, "Best fit: " + d.recommendation() + "\nFree storage: " + MemoryPlanner.human(a.store().freeSpace()), 13, Ui.DIM, false);
        rec.setPadding(0, dp(4), 0, 0);
        banner.addView(rec);
        root.addView(banner);

        if (!a.engine().engineBundled()) {
            LinearLayout warn = Ui.card(a);
            warn.addView(Ui.text(a, "⚠ Engine not bundled in this build", 14, Ui.BAD, true));
            warn.addView(Ui.text(a, "This APK was built without libllama_server.so. Build it with the GitHub Actions workflow.", 13, Ui.DIM, false));
            root.addView(warn);
        }

        loadedSection();
        downloadingSection();
        // New users first see what to download; once they have models, those come first.
        if (a.store().localModels().isEmpty()) {
            catalogSection();
            addSection();
        } else {
            localSection();
            catalogSection();
            addSection();
        }
    }

    private MemoryPlanner.Fit fitFor(long bytes, GgufInfo gi, int ctx) {
        return MemoryPlanner.fit(MemoryPlanner.need(bytes, gi, ctx, a.prefs().kvQuant()), a.engine().device().totalRam);
    }

    // ---- loaded -------------------------------------------------------------------------------

    private void loadedSection() {
        EngineManager e = a.engine();
        if (e.modelFile() == null || e.state() == EngineManager.State.STOPPED) return;
        root.addView(Ui.title(a, "Loaded"));
        LinearLayout c = Ui.card(a);
        String name = e.modelInfo() != null ? e.modelInfo().displayName(e.modelFile().getName()) : e.modelFile().getName();
        c.addView(Ui.text(a, name, 15, Ui.TEXT, true));
        c.addView(Ui.text(a, e.message(), 12.5f, e.state() == EngineManager.State.ERROR ? Ui.BAD : Ui.DIM, false));
        if (e.state() == EngineManager.State.READY) {
            c.addView(Ui.text(a, "Reads: 📝 text & documents" + (e.vision() ? " · 🖼 images" : "") + (e.audio() ? " · 🎧 audio" : ""), 12.5f, Ui.ACCENT2, false));
        }
        LinearLayout row = Ui.hbox(a);
        row.setPadding(0, dp(10), 0, 0);
        TextView chat = Ui.button(a, "Open chat", true);
        chat.setOnClickListener(v -> a.showChat());
        row.addView(chat);
        TextView unload = Ui.button(a, "Unload", false);
        unload.setOnClickListener(v -> e.stop());
        row.addView(unload, Ui.wrap(a, 8));
        c.addView(row);
        root.addView(c);
    }

    // ---- downloads ----------------------------------------------------------------------------

    private void downloadingSection() {
        List<String> names = new ArrayList<>();
        for (Map.Entry<String, ?> en : a.prefs().all().entrySet()) {
            if (en.getKey().startsWith("dl_")) names.add(en.getKey().substring(3));
        }
        if (names.isEmpty()) return;
        root.addView(Ui.title(a, "Downloading"));
        for (String n : names) {
            LinearLayout c = Ui.card(a);
            c.addView(Ui.oneLine(Ui.text(a, n.endsWith(".mmproj.gguf") ? "Adapter for " + n.replace(".mmproj.gguf", "") : n, 14, Ui.TEXT, true)));
            ProgressBar bar = Ui.bar(a);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(6));
            bl.topMargin = dp(8);
            bl.bottomMargin = dp(6);
            c.addView(bar, bl);
            LinearLayout row = Ui.hbox(a);
            TextView status = Ui.text(a, "starting…", 12, Ui.DIM, false);
            row.addView(status, Ui.weight(1));
            TextView cancel = Ui.button(a, "Cancel", false);
            cancel.setOnClickListener(v -> {
                a.store().cancel(n);
                rebuild();
            });
            row.addView(cancel);
            c.addView(row);
            root.addView(c);
            progressRows.add(new Object[]{n, bar, status});
        }
        TextView hint = Ui.text(a, "Downloads run in Android's download manager and continue if you leave the app.", 12, Ui.DIM, false);
        hint.setPadding(dp(4), 0, 0, dp(4));
        root.addView(hint);
    }

    // ---- local models -------------------------------------------------------------------------

    private void localSection() {
        List<File> files = a.store().localModels();
        root.addView(Ui.title(a, "On this phone (" + files.size() + ")"));
        if (files.isEmpty()) {
            LinearLayout c = Ui.card(a);
            c.addView(Ui.text(a, "No models yet. Download a recommended one below, import a .gguf file, or search Hugging Face.", 14, Ui.DIM, false));
            root.addView(c);
            return;
        }
        for (File f : files) root.addView(localCard(f));
    }

    private View localCard(File f) {
        LinearLayout c = Ui.card(a);
        TextView title = Ui.text(a, f.getName(), 15, Ui.TEXT, true);
        TextView meta = Ui.text(a, MemoryPlanner.human(f.length()) + " · reading header…", 12, Ui.DIM, false);
        TextView caps = Ui.text(a, "", 12.5f, Ui.ACCENT2, false);
        LinearLayout fitRow = Ui.hbox(a);
        fitRow.setPadding(0, dp(6), 0, 0);
        c.addView(title);
        c.addView(meta);
        c.addView(caps);
        c.addView(fitRow);
        LinearLayout row = Ui.hbox(a);
        row.setPadding(0, dp(10), 0, 0);
        c.addView(row);

        a.bg().execute(() -> {
            try {
                GgufInfo gi = a.store().info(f);
                ModelStore.Caps cp = gi.isMmproj() ? new ModelStore.Caps() : a.store().caps(f);
                a.ui(() -> fillLocal(f, gi, cp, title, meta, caps, fitRow, row));
            } catch (Exception ex) {
                a.ui(() -> {
                    meta.setText("⚠ Unreadable GGUF: " + ex.getMessage());
                    row.addView(deleteButton(f));
                });
            }
        });
        return c;
    }

    private TextView deleteButton(File f) {
        TextView del = Ui.button(a, "Delete", false);
        del.setOnClickListener(v -> Ui.dialog(a)
                .setTitle("Delete model?")
                .setMessage(f.getName() + " (" + MemoryPlanner.human(f.length()) + ") and its adapter, if any, will be removed.")
                .setPositiveButton("Delete", (dd, w) -> {
                    EngineManager e = a.engine();
                    if (f.equals(e.modelFile())) e.stop();
                    e.forgetSnapshots(f);
                    a.store().delete(f);
                    rebuild();
                })
                .setNegativeButton("Cancel", null)
                .show());
        return del;
    }

    private void fillLocal(File f, GgufInfo gi, ModelStore.Caps cp, TextView title, TextView meta, TextView caps,
                           LinearLayout fitRow, LinearLayout row) {
        if (gi.isMmproj()) {
            title.setText("Adapter: " + f.getName());
            meta.setText("Image/audio adapter (" + (gi.projectorType == null ? "mmproj" : gi.projectorType) + ") · "
                    + MemoryPlanner.human(f.length()) + ". It must be attached to its matching model.");
            caps.setText((gi.clipVision ? "🖼 Images " : "") + (gi.clipAudio ? "🎧 Audio" : ""));
            TextView attach = Ui.button(a, "Attach to a model", true);
            attach.setOnClickListener(v -> pairAdapter(f));
            row.addView(attach);
            row.addView(deleteButton(f), Ui.wrap(a, 8));
            return;
        }
        title.setText(gi.displayName(f.getName()));
        meta.setText(String.format(Locale.US, "%s · %s · %s · %d layers · trained ctx %s%s",
                f.getName(), MemoryPlanner.human(f.length()), gi.architecture, gi.blockCount,
                gi.contextLength >= 1024 ? (gi.contextLength / 1024) + "K" : String.valueOf(gi.contextLength),
                gi.supportsThinking() ? " · thinking" : ""));
        caps.setText("Reads: " + cp.label().replace("📝 ", "📝 ") + (cp.adapterSize > 0 ? "  (adapter " + MemoryPlanner.human(cp.adapterSize) + ")" : ""));
        int ctx = a.engine().planContext(f, gi, a.prefs().preset());
        long need = MemoryPlanner.need(a.engine().weightBytes(f), gi, ctx, a.prefs().kvQuant());
        MemoryPlanner.Fit fit = MemoryPlanner.fit(need, a.engine().device().totalRam);
        fitRow.removeAllViews();
        fitRow.addView(Ui.badge(a, fit.label, Ui.fitColor(fit)));
        fitRow.addView(Ui.text(a, "  ctx " + ctx + " · needs ~" + MemoryPlanner.human(need) + " · " + gi.quantName(), 12, Ui.DIM, false));

        EngineManager e = a.engine();
        boolean isLoaded = f.equals(e.modelFile()) && e.state() != EngineManager.State.STOPPED;
        TextView load = Ui.button(a, isLoaded ? "Reload" : "Load", true);
        load.setOnClickListener(v -> a.loadModel(f));
        row.addView(load);
        TextView details = Ui.button(a, "Details", false);
        details.setOnClickListener(v -> showDetails(f, gi, cp));
        row.addView(details, Ui.wrap(a, 8));
        row.addView(deleteButton(f), Ui.wrap(a, 8));

        Catalog.Entry ce = Catalog.byLocalName(f.getName());
        if (cp.adapterSize == 0 && ce != null && ce.mmproj != null && !a.store().isDownloading(ModelStore.mmprojName(f.getName()))) {
            TextView get = Ui.button(a, "Get " + (ce.audio ? "audio" : "image") + " adapter (" + MemoryPlanner.human(ce.mmprojSize) + ")", false);
            get.setOnClickListener(v -> startDownload(ce.mmprojUrl(), ModelStore.mmprojName(f.getName()), ce.title + " adapter", ce.mmprojSize));
            LinearLayout.LayoutParams lp = Ui.wrap(a, 0);
            lp.topMargin = dp(8);
            ((LinearLayout) row.getParent()).addView(get, lp);
        } else if (cp.adapterSize > 0) {
            TextView rm = Ui.button(a, "Remove adapter", false);
            rm.setOnClickListener(v -> {
                File mm = a.store().mmprojFor(f);
                if (mm != null) mm.delete();
                if (f.equals(e.modelFile())) Ui.toast(a, "Reload the model to apply");
                rebuild();
            });
            LinearLayout.LayoutParams lp = Ui.wrap(a, 0);
            lp.topMargin = dp(8);
            ((LinearLayout) row.getParent()).addView(rm, lp);
        }
    }

    private void showDetails(File f, GgufInfo gi, ModelStore.Caps cp) {
        double kvq = gi.kvBytesPerToken(MemoryPlanner.bytesPerKvElement(true)) * 1024;
        double kvf = gi.kvBytesPerToken(MemoryPlanner.bytesPerKvElement(false)) * 1024;
        String s = "File: " + f.getName()
                + "\nSize: " + MemoryPlanner.human(f.length())
                + "\nArchitecture: " + gi.architecture
                + "\nQuantization: " + gi.quantName()
                + "\nSize label: " + (gi.sizeLabel == null ? "-" : gi.sizeLabel)
                + "\nLayers: " + gi.blockCount + " · embedding " + gi.embeddingLength
                + "\nAttention heads: " + gi.headCount + " · KV heads " + (gi.headCountKv == null ? gi.headCount : arr(gi.headCountKv))
                + "\nTrained context: " + gi.contextLength
                + "\nKV cache per 1K tokens: " + MemoryPlanner.human((long) kvq) + " (q8_0) / " + MemoryPlanner.human((long) kvf) + " (f16)"
                + "\nChat template: " + (gi.hasChatTemplate() ? "yes" : "no (raw completion style)")
                + "\nThinking mode: " + (gi.supportsThinking() ? "yes" : "no")
                + "\nReads: " + cp.label()
                + (cp.adapterSize > 0 ? "\nAdapter: " + ModelStore.mmprojName(f.getName()) + " (" + MemoryPlanner.human(cp.adapterSize) + ")" : "")
                + "\n\nPath: " + f.getAbsolutePath();
        TextView tv = Ui.text(a, s, 13, Ui.TEXT, false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(22), dp(8), dp(22), 0);
        ScrollView sv = new ScrollView(a);
        sv.addView(tv);
        Ui.dialog(a).setTitle(gi.displayName(f.getName())).setView(sv).setPositiveButton("OK", null).show();
    }

    private static String arr(long[] v) {
        if (v.length == 1) return String.valueOf(v[0]);
        long min = Long.MAX_VALUE, max = 0;
        for (long x : v) {
            min = Math.min(min, x);
            max = Math.max(max, x);
        }
        return min == max ? String.valueOf(max) : min + "–" + max + " (per layer)";
    }

    /** Attach an imported adapter file to one of the models on the phone. */
    private void pairAdapter(File adapter) {
        List<File> models = new ArrayList<>();
        for (File f : a.store().localModels()) if (!f.equals(adapter) && !a.store().isAdapter(f)) models.add(f);
        if (models.isEmpty()) {
            Ui.toast(a, "Download or import the matching model first");
            return;
        }
        String[] names = new String[models.size()];
        for (int i = 0; i < names.length; i++) names[i] = models.get(i).getName();
        Ui.dialog(a).setTitle("Attach adapter to which model?")
                .setItems(names, (d, w) -> {
                    try {
                        a.store().pairAdapter(adapter, models.get(w));
                        Ui.toast(a, "Attached. Load the model to use images/audio.");
                    } catch (Exception ex) {
                        Ui.toast(a, ex.getMessage());
                    }
                    rebuild();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---- import + Hugging Face search -----------------------------------------------------------

    private void addSection() {
        root.addView(Ui.title(a, "Find more models"));
        LinearLayout c = Ui.card(a);
        c.addView(Ui.text(a, "Search Hugging Face (GGUF models)", 13.5f, Ui.TEXT, true));
        LinearLayout srow = Ui.hbox(a);
        srow.setPadding(0, dp(6), 0, 0);
        String prev = searchInput != null ? searchInput.getText().toString() : "";
        searchInput = Ui.input(a, "e.g. qwen3, gemma vision, phi", false);
        searchInput.setText(prev);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener((v, id, ev) -> {
            runSearch();
            return true;
        });
        srow.addView(searchInput, Ui.weight(1));
        TextView go = Ui.button(a, "Search", true);
        go.setOnClickListener(v -> runSearch());
        srow.addView(go, Ui.wrap(a, 8));
        c.addView(srow);
        searchResults = Ui.vbox(a);
        c.addView(searchResults);

        TextView have = Ui.text(a, "Already have a .gguf file?", 13.5f, Ui.TEXT, true);
        have.setPadding(0, dp(16), 0, dp(6));
        c.addView(have);
        LinearLayout row = Ui.hbox(a);
        TextView imp = Ui.button(a, "Import .gguf file", false);
        imp.setOnClickListener(v -> a.pickGguf());
        row.addView(imp);
        TextView rescan = Ui.button(a, "Rescan", false);
        rescan.setOnClickListener(v -> rebuild());
        row.addView(rescan, Ui.wrap(a, 8));
        c.addView(row);
        TextView hint = Ui.text(a, "Tip: in Chrome, open a model page on huggingface.co and Share it to Ekant. From a PC: adb push model.gguf "
                + a.store().dir().getAbsolutePath() + "/  then tap Rescan.", 11.5f, Ui.DIM, false);
        hint.setTextIsSelectable(true);
        hint.setPadding(0, dp(8), 0, 0);
        c.addView(hint);
        root.addView(c);
    }

    private void runSearch() {
        String q = searchInput.getText().toString().trim();
        if (q.isEmpty()) return;
        searchResults.removeAllViews();
        searchResults.addView(Ui.text(a, "Searching…", 12, Ui.DIM, false));
        a.bg().execute(() -> {
            try {
                List<HfApi.Repo> repos = HfApi.search(q, a.prefs().hfToken());
                a.ui(() -> showResults(repos));
            } catch (Exception ex) {
                a.ui(() -> {
                    searchResults.removeAllViews();
                    searchResults.addView(Ui.text(a, "⚠ " + ex.getMessage(), 12, Ui.BAD, false));
                });
            }
        });
    }

    private void showResults(List<HfApi.Repo> repos) {
        searchResults.removeAllViews();
        if (repos.isEmpty()) {
            searchResults.addView(Ui.text(a, "No GGUF repos found.", 12, Ui.DIM, false));
            return;
        }
        for (HfApi.Repo r : repos) {
            LinearLayout item = Ui.vbox(a);
            item.setBackground(Ui.ripple(a, Ui.SURFACE2, 12, Ui.STROKE));
            item.setPadding(dp(10), dp(8), dp(10), dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(6);
            item.setLayoutParams(lp);
            item.addView(Ui.text(a, r.id, 14, Ui.TEXT, true));
            boolean vis = r.task.contains("image") || r.id.toLowerCase(Locale.US).matches(".*(vl|vision|llava|smolvlm|gemma-3-[0-9]+b|gemma-4).*");
            item.addView(Ui.text(a, "⬇ " + compact(r.downloads) + " · ♥ " + compact(r.likes) + (r.task.isEmpty() ? "" : " · " + r.task)
                    + (vis ? " · may support images" : ""), 12, Ui.DIM, false));
            item.setOnClickListener(v -> openRepo(r.id));
            searchResults.addView(item);
        }
    }

    public void openRepo(String repo) {
        Ui.toast(a, "Listing files in " + repo + "…");
        a.bg().execute(() -> {
            try {
                List<HfApi.FileEntry> files = HfApi.listGguf(repo, a.prefs().hfToken());
                a.ui(() -> showFiles(repo, files));
            } catch (Exception ex) {
                a.ui(() -> Ui.toast(a, ex.getMessage()));
            }
        });
    }

    private void showFiles(String repo, List<HfApi.FileEntry> all) {
        List<HfApi.FileEntry> files = new ArrayList<>();
        List<HfApi.FileEntry> adapters = new ArrayList<>();
        for (HfApi.FileEntry f : all) {
            if (f.mmproj) adapters.add(f);
            else if (!f.splitPart || f.firstSplit) files.add(f);
        }
        if (files.isEmpty()) {
            Ui.toast(a, "No usable GGUF files in " + repo);
            return;
        }
        HfApi.FileEntry adapter = pickAdapter(adapters);
        String[] labels = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            HfApi.FileEntry f = files.get(i);
            MemoryPlanner.Fit fit = fitFor(f.size + (adapter == null ? 0 : adapter.size), null, 4096);
            labels[i] = f.fileName() + "\n" + MemoryPlanner.human(f.size) + " · " + fit.label
                    + (f.splitPart ? " · split file (not supported)" : "");
        }
        Ui.dialog(a)
                .setTitle(repo + (adapter != null ? "  ·  has image/audio adapter" : ""))
                .setItems(labels, (d, which) -> {
                    HfApi.FileEntry f = files.get(which);
                    if (f.splitPart) {
                        Ui.toast(a, "Split GGUFs are not supported yet. Pick a single-file quant.");
                        return;
                    }
                    startDownload(f.url(), f.fileName(), repo + " · " + f.fileName(), f.size);
                    if (adapter != null) offerAdapter(repo, f, adapter);
                })
                .setNegativeButton("Close", null)
                .show();
    }

    /** Prefer Q8_0, then F16/BF16, then anything; skip F32 unless it is the only one. */
    private static HfApi.FileEntry pickAdapter(List<HfApi.FileEntry> adapters) {
        HfApi.FileEntry best = null;
        int bestScore = -1;
        for (HfApi.FileEntry f : adapters) {
            String n = f.fileName().toLowerCase(Locale.US);
            int s = n.contains("q8_0") ? 4 : n.contains("f16") && !n.contains("bf16") ? 3 : n.contains("bf16") ? 2 : n.contains("f32") ? 0 : 1;
            if (s > bestScore) {
                bestScore = s;
                best = f;
            }
        }
        return best;
    }

    private void offerAdapter(String repo, HfApi.FileEntry model, HfApi.FileEntry adapter) {
        Ui.dialog(a).setTitle("Also get the image/audio adapter?")
                .setMessage("This repo has an adapter (" + adapter.fileName() + ", " + MemoryPlanner.human(adapter.size)
                        + "). With it, the model can read photos (and audio if it supports it). It uses extra RAM.")
                .setPositiveButton("Download adapter", (d, w) ->
                        startDownload(adapter.url(), ModelStore.mmprojName(model.fileName()), repo + " adapter", adapter.size))
                .setNegativeButton("Text only", null).show();
    }

    // ---- catalog ------------------------------------------------------------------------------

    private void catalogSection() {
        root.addView(Ui.title(a, "Recommended for phones"));
        boolean adapters = a.prefs().loadAdapters();
        for (Catalog.Entry m : Catalog.MODELS) {
            LinearLayout c = Ui.card(a);
            LinearLayout head = Ui.hbox(a);
            head.addView(Ui.text(a, m.title, 15, Ui.TEXT, true), Ui.weight(1));
            long bytes = adapters ? m.totalSize() : m.size;
            MemoryPlanner.Fit fit = fitFor(bytes, null, 4096);
            head.addView(Ui.badge(a, fit.label, Ui.fitColor(fit)));
            c.addView(head);
            c.addView(Ui.text(a, m.params + " · " + MemoryPlanner.human(m.totalSize()) + " · " + m.bestFor, 12.5f, Ui.TEXT, false));
            c.addView(Ui.text(a, m.capsLabel(), 12.5f, Ui.ACCENT2, false));
            c.addView(Ui.text(a, m.note + "  (" + m.repo + ")", 12, Ui.DIM, false));
            LinearLayout row = Ui.hbox(a);
            row.setPadding(0, dp(10), 0, 0);
            String local = m.local();
            if (a.store().has(local)) {
                TextView load = Ui.button(a, "Load", true);
                load.setOnClickListener(v -> a.loadModel(a.store().file(local)));
                row.addView(load);
                boolean needAdapter = m.mmproj != null && a.store().mmprojFor(a.store().file(local)) == null
                        && !a.store().isDownloading(ModelStore.mmprojName(local));
                if (needAdapter) {
                    TextView get = Ui.button(a, "Get adapter", false);
                    get.setOnClickListener(v -> startDownload(m.mmprojUrl(), ModelStore.mmprojName(local), m.title + " adapter", m.mmprojSize));
                    row.addView(get, Ui.wrap(a, 8));
                } else {
                    row.addView(Ui.text(a, "  ✓ on this phone", 12.5f, Ui.GOOD, false));
                }
            } else if (a.store().isDownloading(local)) {
                row.addView(Ui.text(a, "Downloading… (see top)", 12.5f, Ui.WARN, false));
            } else {
                TextView dl = Ui.button(a, "Download " + MemoryPlanner.human(m.totalSize()), fit != MemoryPlanner.Fit.TOO_BIG);
                dl.setOnClickListener(v -> {
                    Runnable go = () -> {
                        startDownload(m.url(), local, m.title, m.size);
                        if (m.mmproj != null) startDownload(m.mmprojUrl(), ModelStore.mmprojName(local), m.title + " adapter", m.mmprojSize);
                    };
                    if (fit == MemoryPlanner.Fit.TOO_BIG) {
                        Ui.dialog(a)
                                .setTitle("Too big for this phone")
                                .setMessage(m.title + " will likely be stopped by Android or run very slowly with "
                                        + MemoryPlanner.human(a.engine().device().totalRam) + " RAM. Download anyway?")
                                .setPositiveButton("Download", (d, w) -> go.run())
                                .setNegativeButton("Cancel", null)
                                .show();
                    } else {
                        go.run();
                    }
                });
                row.addView(dl);
            }
            c.addView(row);
            root.addView(c);
        }
        TextView lic = Ui.text(a, "Each model has its own license (see its Hugging Face page). Ekant only downloads the files you pick.", 11.5f, Ui.DIM, false);
        lic.setPadding(dp(4), dp(4), dp(4), 0);
        root.addView(lic);
    }

    private void startDownload(String url, String fileName, String title, long size) {
        if (a.store().has(fileName)) {
            Ui.toast(a, "Already on this phone");
            return;
        }
        if (size > 0 && a.store().freeSpace() < size + 200L * MemoryPlanner.MB) {
            Ui.toast(a, "Not enough storage: need " + MemoryPlanner.human(size) + ", free " + MemoryPlanner.human(a.store().freeSpace()));
            return;
        }
        try {
            a.store().startDownload(url, fileName, title);
            Ui.toast(a, "Download started: " + title);
        } catch (Exception ex) {
            Ui.toast(a, "Download failed: " + ex.getMessage());
        }
        rebuild();
    }

    // ---- import -------------------------------------------------------------------------------

    public void importUri(Uri uri) {
        LinearLayout box = Ui.vbox(a);
        box.setPadding(dp(22), dp(12), dp(22), dp(4));
        TextView status = Ui.text(a, "Checking file…", 13, Ui.TEXT, false);
        ProgressBar bar = Ui.bar(a);
        box.addView(status);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, dp(6));
        bl.topMargin = dp(10);
        box.addView(bar, bl);
        AlertDialog dlg = Ui.dialog(a).setTitle("Importing model").setView(box).setCancelable(false).show();
        a.bg().execute(() -> {
            try {
                File f = a.store().importUri(uri, (done, total) -> a.ui(() -> {
                    status.setText("Copying " + MemoryPlanner.human(done) + (total > 0 ? " / " + MemoryPlanner.human(total) : ""));
                    if (total > 0) bar.setProgress((int) (1000L * done / total));
                }));
                GgufInfo gi = a.store().info(f);
                a.ui(() -> {
                    dlg.dismiss();
                    rebuild();
                    if (gi.isMmproj()) {
                        Ui.toast(a, "That's an image/audio adapter");
                        pairAdapter(f);
                    } else {
                        Ui.toast(a, "Imported " + f.getName());
                    }
                });
            } catch (Exception ex) {
                a.ui(() -> {
                    dlg.dismiss();
                    Ui.dialog(a).setTitle("Import failed").setMessage(String.valueOf(ex.getMessage()))
                            .setPositiveButton("OK", null).show();
                });
            }
        });
    }

    private static String compact(long n) {
        if (n >= 1_000_000) return String.format(Locale.US, "%.1fM", n / 1e6);
        if (n >= 1_000) return String.format(Locale.US, "%.1fK", n / 1e3);
        return String.valueOf(n);
    }
}
