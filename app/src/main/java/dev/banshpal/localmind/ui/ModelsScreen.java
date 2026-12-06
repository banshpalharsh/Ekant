package dev.banshpal.localmind.ui;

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

import dev.banshpal.localmind.DeviceProfile;
import dev.banshpal.localmind.EngineManager;
import dev.banshpal.localmind.MainActivity;
import dev.banshpal.localmind.ModelStore;
import dev.banshpal.localmind.core.Catalog;
import dev.banshpal.localmind.core.GgufInfo;
import dev.banshpal.localmind.core.HfApi;
import dev.banshpal.localmind.core.MemoryPlanner;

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
                    if (p.status == DownloadManager.STATUS_PAUSED) s += " · paused (waiting for network/Wi-Fi)";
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
        ScrollView sv = new ScrollView(a);
        root = Ui.vbox(a);
        root.setPadding(dp(12), 0, dp(12), dp(24));
        sv.addView(root);
        rebuild();
        return sv;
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
        banner.addView(Ui.text(a, "📱 " + MemoryPlanner.human(d.totalRam) + " RAM · " + d.recommendedThreads
                + " fast cores · " + d.kernelTier(), 13, Ui.TEXT, true));
        TextView rec = Ui.text(a, "Best fit: " + d.recommendation() + "\nFree storage: " + MemoryPlanner.human(a.store().freeSpace()), 13, Ui.DIM, false);
        rec.setPadding(0, dp(4), 0, 0);
        banner.addView(rec);
        root.addView(banner);

        if (!a.engine().engineBundled()) {
            LinearLayout warn = Ui.card(a);
            warn.addView(Ui.text(a, "⚠ Engine not bundled in this build", 14, Ui.BAD, true));
            warn.addView(Ui.text(a, "This APK was built without libllama_server.so. Build it with the GitHub Actions workflow (it compiles llama.cpp for arm64 with the Android NDK).", 13, Ui.DIM, false));
            root.addView(warn);
        }

        loadedSection();
        downloadingSection();
        localSection();
        addSection();
        catalogSection();
    }

    // ---- loaded -------------------------------------------------------------------------------

    private void loadedSection() {
        EngineManager e = a.engine();
        if (e.modelFile() == null || e.state() == EngineManager.State.STOPPED) return;
        root.addView(Ui.title(a, "Loaded"));
        LinearLayout c = Ui.card(a);
        String name = e.modelInfo() != null ? e.modelInfo().displayName(e.modelFile().getName()) : e.modelFile().getName();
        c.addView(Ui.text(a, name, 15, Ui.TEXT, true));
        c.addView(Ui.text(a, e.state() + " · " + e.message(), 12, e.state() == EngineManager.State.ERROR ? Ui.BAD : Ui.DIM, false));
        LinearLayout row = Ui.hbox(a);
        row.setPadding(0, dp(10), 0, 0);
        TextView unload = Ui.button(a, "Unload", false);
        unload.setOnClickListener(v -> e.stop());
        row.addView(unload);
        TextView chat = Ui.button(a, "Open chat", true);
        chat.setOnClickListener(v -> a.showTab(MainActivity.TAB_CHAT));
        row.addView(chat, Ui.wrap(a, 8));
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
            c.addView(Ui.text(a, n, 14, Ui.TEXT, true));
            ProgressBar bar = Ui.bar(a);
            c.addView(bar);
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
        TextView hint = Ui.text(a, "Downloads run in Android's download manager: they continue if you leave the app.", 12, Ui.DIM, false);
        hint.setPadding(dp(4), 0, 0, dp(4));
        root.addView(hint);
    }

    // ---- local models -------------------------------------------------------------------------

    private void localSection() {
        List<File> files = a.store().localModels();
        root.addView(Ui.title(a, "On this phone (" + files.size() + ")"));
        if (files.isEmpty()) {
            LinearLayout c = Ui.card(a);
            c.addView(Ui.text(a, "No models yet. Download one below, import a .gguf file, or search Hugging Face.", 14, Ui.DIM, false));
            root.addView(c);
            return;
        }
        for (File f : files) root.addView(localCard(f));
    }

    private View localCard(File f) {
        LinearLayout c = Ui.card(a);
        TextView title = Ui.text(a, f.getName(), 15, Ui.TEXT, true);
        TextView meta = Ui.text(a, MemoryPlanner.human(f.length()) + " · reading header…", 12, Ui.DIM, false);
        LinearLayout fitRow = Ui.hbox(a);
        fitRow.setPadding(0, dp(6), 0, 0);
        c.addView(title);
        c.addView(meta);
        c.addView(fitRow);

        EngineManager e = a.engine();
        boolean isLoaded = f.equals(e.modelFile()) && e.state() != EngineManager.State.STOPPED;
        LinearLayout row = Ui.hbox(a);
        row.setPadding(0, dp(10), 0, 0);
        TextView load = Ui.button(a, isLoaded ? "Reload" : "▶ Load", true);
        load.setOnClickListener(v -> a.loadModel(f));
        row.addView(load);
        TextView details = Ui.button(a, "Details", false);
        row.addView(details, Ui.wrap(a, 8));
        TextView del = Ui.button(a, "Delete", false);
        del.setOnClickListener(v -> new AlertDialog.Builder(a)
                .setTitle("Delete model?")
                .setMessage(f.getName() + " (" + MemoryPlanner.human(f.length()) + ")")
                .setPositiveButton("Delete", (dd, w) -> {
                    if (f.equals(e.modelFile())) e.stop();
                    e.forgetSnapshots(f);
                    a.store().delete(f);
                    rebuild();
                })
                .setNegativeButton("Cancel", null)
                .show());
        row.addView(del, Ui.wrap(a, 8));
        c.addView(row);

        a.bg().execute(() -> {
            try {
                GgufInfo gi = a.store().info(f);
                a.ui(() -> fillLocal(f, gi, title, meta, fitRow, details));
            } catch (Exception ex) {
                a.ui(() -> meta.setText("⚠ Unreadable GGUF: " + ex.getMessage()));
            }
        });
        return c;
    }

    private void fillLocal(File f, GgufInfo gi, TextView title, TextView meta, LinearLayout fitRow, TextView details) {
        title.setText(gi.displayName(f.getName()));
        meta.setText(String.format(Locale.US, "%s · %s · %s · %d layers · trained ctx %s%s",
                f.getName(), MemoryPlanner.human(f.length()), gi.architecture, gi.blockCount,
                gi.contextLength >= 1024 ? (gi.contextLength / 1024) + "K" : String.valueOf(gi.contextLength),
                gi.supportsThinking() ? " · thinking" : ""));
        int ctx = a.engine().planContext(f, gi, a.prefs().preset());
        long need = MemoryPlanner.need(f.length(), gi, ctx, a.prefs().kvQuant());
        MemoryPlanner.Fit fit = MemoryPlanner.fit(need, a.engine().device().totalRam);
        fitRow.removeAllViews();
        fitRow.addView(Ui.badge(a, fit.label, fit.color));
        TextView t = Ui.text(a, "  ctx " + ctx + " · needs ~" + MemoryPlanner.human(need) + " · " + gi.quantName(), 12, Ui.DIM, false);
        fitRow.addView(t);
        details.setOnClickListener(v -> showDetails(f, gi));
    }

    private void showDetails(File f, GgufInfo gi) {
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
                + "\n\nPath: " + f.getAbsolutePath();
        TextView tv = Ui.text(a, s, 13, Ui.TEXT, false);
        tv.setTextIsSelectable(true);
        tv.setPadding(dp(20), dp(8), dp(20), 0);
        new AlertDialog.Builder(a).setTitle(gi.displayName(f.getName())).setView(tv).setPositiveButton("OK", null).show();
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

    // ---- import + Hugging Face search -----------------------------------------------------------

    private void addSection() {
        root.addView(Ui.title(a, "Add a model"));
        LinearLayout c = Ui.card(a);
        LinearLayout row = Ui.hbox(a);
        TextView imp = Ui.button(a, "📂 Import .gguf", true);
        imp.setOnClickListener(v -> a.pickGguf());
        row.addView(imp);
        TextView rescan = Ui.button(a, "Rescan", false);
        rescan.setOnClickListener(v -> rebuild());
        row.addView(rescan, Ui.wrap(a, 8));
        c.addView(row);
        TextView hint = Ui.text(a, "From a PC: adb push model.gguf " + a.store().dir().getAbsolutePath() + "/  then tap Rescan.", 12, Ui.DIM, false);
        hint.setTextIsSelectable(true);
        hint.setPadding(0, dp(8), 0, dp(12));
        c.addView(hint);

        c.addView(Ui.text(a, "Search Hugging Face (GGUF only)", 13, Ui.TEXT, true));
        LinearLayout srow = Ui.hbox(a);
        srow.setPadding(0, dp(6), 0, 0);
        String prev = searchInput != null ? searchInput.getText().toString() : "";
        searchInput = Ui.input(a, "e.g. qwen3, llama 3.2 1b, phi", false);
        searchInput.setText(prev);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setOnEditorActionListener((v, id, ev) -> {
            runSearch();
            return true;
        });
        srow.addView(searchInput, Ui.weight(1));
        TextView go = Ui.button(a, "Search", false);
        go.setOnClickListener(v -> runSearch());
        srow.addView(go, Ui.wrap(a, 8));
        c.addView(srow);
        searchResults = Ui.vbox(a);
        c.addView(searchResults);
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
            item.addView(Ui.text(a, "⬇ " + compact(r.downloads) + " · ♥ " + compact(r.likes) + (r.task.isEmpty() ? "" : " · " + r.task), 12, Ui.DIM, false));
            item.setOnClickListener(v -> openRepo(r.id));
            searchResults.addView(item);
        }
    }

    public void openRepo(String repo) {
        Ui.toast(a, "Listing files…");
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
        for (HfApi.FileEntry f : all) if (!f.mmproj && (!f.splitPart || f.firstSplit)) files.add(f);
        if (files.isEmpty()) {
            Ui.toast(a, "No usable GGUF files in " + repo);
            return;
        }
        long ram = a.engine().device().totalRam;
        boolean kvq = a.prefs().kvQuant();
        String[] labels = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            HfApi.FileEntry f = files.get(i);
            MemoryPlanner.Fit fit = MemoryPlanner.fit(MemoryPlanner.need(f.size, null, 4096, kvq), ram);
            labels[i] = f.fileName() + "\n" + MemoryPlanner.human(f.size) + " · " + fit.label
                    + (f.splitPart ? " · split file (not supported)" : "");
        }
        new AlertDialog.Builder(a)
                .setTitle(repo)
                .setItems(labels, (d, which) -> {
                    HfApi.FileEntry f = files.get(which);
                    if (f.splitPart) {
                        Ui.toast(a, "Split GGUFs are not supported yet. Pick a single-file quant.");
                        return;
                    }
                    startDownload(f.url(), f.fileName(), repo + " · " + f.fileName(), f.size);
                })
                .setNegativeButton("Close", null)
                .show();
    }

    // ---- catalog ------------------------------------------------------------------------------

    private void catalogSection() {
        root.addView(Ui.title(a, "Recommended for phones"));
        long ram = a.engine().device().totalRam;
        boolean kvq = a.prefs().kvQuant();
        for (Catalog.Entry m : Catalog.MODELS) {
            LinearLayout c = Ui.card(a);
            LinearLayout head = Ui.hbox(a);
            head.addView(Ui.text(a, m.title, 15, Ui.TEXT, true), Ui.weight(1));
            MemoryPlanner.Fit fit = MemoryPlanner.fit(MemoryPlanner.need(m.size, null, 4096, kvq), ram);
            head.addView(Ui.badge(a, fit.label, fit.color));
            c.addView(head);
            c.addView(Ui.text(a, m.params + " · " + MemoryPlanner.human(m.size) + " · " + m.bestFor, 12, Ui.ACCENT2, false));
            c.addView(Ui.text(a, m.note + "  (" + m.repo + ")", 12, Ui.DIM, false));
            LinearLayout row = Ui.hbox(a);
            row.setPadding(0, dp(10), 0, 0);
            if (a.store().has(m.file)) {
                TextView load = Ui.button(a, "▶ Load", true);
                load.setOnClickListener(v -> a.loadModel(a.store().file(m.file)));
                row.addView(load);
                row.addView(Ui.text(a, "  ✓ on this phone", 12, Ui.GOOD, false));
            } else if (a.store().isDownloading(m.file)) {
                row.addView(Ui.text(a, "Downloading… (see top)", 12, Ui.WARN, false));
            } else {
                TextView dl = Ui.button(a, "⬇ Download " + MemoryPlanner.human(m.size), fit != MemoryPlanner.Fit.TOO_BIG);
                dl.setOnClickListener(v -> {
                    if (fit == MemoryPlanner.Fit.TOO_BIG) {
                        new AlertDialog.Builder(a)
                                .setTitle("Too big for this phone")
                                .setMessage(m.title + " will likely be killed by Android or run very slowly with "
                                        + MemoryPlanner.human(ram) + " RAM. Download anyway?")
                                .setPositiveButton("Download", (d, w) -> startDownload(m.url(), m.file, m.title, m.size))
                                .setNegativeButton("Cancel", null)
                                .show();
                    } else {
                        startDownload(m.url(), m.file, m.title, m.size);
                    }
                });
                row.addView(dl);
            }
            c.addView(row);
            root.addView(c);
        }
        TextView lic = Ui.text(a, "Each model has its own license (shown on its Hugging Face page). LocalMind only downloads the files you pick.", 11, Ui.DIM, false);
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
            Ui.toast(a, "Download started");
        } catch (Exception ex) {
            Ui.toast(a, "Download failed: " + ex.getMessage());
        }
        rebuild();
    }

    // ---- import -------------------------------------------------------------------------------

    public void importUri(Uri uri) {
        LinearLayout box = Ui.vbox(a);
        box.setPadding(dp(20), dp(12), dp(20), dp(4));
        TextView status = Ui.text(a, "Checking file…", 13, Ui.TEXT, false);
        ProgressBar bar = Ui.bar(a);
        box.addView(status);
        box.addView(bar);
        AlertDialog dlg = new AlertDialog.Builder(a).setTitle("Importing model").setView(box).setCancelable(false).show();
        a.bg().execute(() -> {
            try {
                File f = a.store().importUri(uri, (done, total) -> a.ui(() -> {
                    status.setText("Copying " + MemoryPlanner.human(done) + (total > 0 ? " / " + MemoryPlanner.human(total) : ""));
                    if (total > 0) bar.setProgress((int) (1000L * done / total));
                }));
                a.store().info(f);
                a.ui(() -> {
                    dlg.dismiss();
                    Ui.toast(a, "Imported " + f.getName());
                    rebuild();
                });
            } catch (Exception ex) {
                a.ui(() -> {
                    dlg.dismiss();
                    new AlertDialog.Builder(a).setTitle("Import failed").setMessage(String.valueOf(ex.getMessage()))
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
