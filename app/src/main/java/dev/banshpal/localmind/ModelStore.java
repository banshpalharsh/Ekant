package dev.banshpal.localmind;

import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dev.banshpal.localmind.core.GgufInfo;
import dev.banshpal.localmind.core.GgufReader;

/** Model files on the phone: downloads (system DownloadManager), imports, metadata cache. */
public final class ModelStore {
    private final Context ctx;
    private final Prefs prefs;
    private final DownloadManager dm;
    private final Map<String, GgufInfo> infoCache = new HashMap<>();

    public ModelStore(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.prefs = new Prefs(this.ctx);
        this.dm = (DownloadManager) this.ctx.getSystemService(Context.DOWNLOAD_SERVICE);
    }

    /** App-specific external storage: no permission needed, deleted with the app, adb-pushable. */
    public File dir() {
        File d = ctx.getExternalFilesDir("models");
        if (d == null) d = new File(ctx.getFilesDir(), "models");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public List<File> localModels() {
        File[] files = dir().listFiles();
        List<File> out = new ArrayList<>();
        if (files == null) return out;
        Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : files) {
            String n = f.getName();
            if (!f.isFile() || n.startsWith(".") || !n.toLowerCase(java.util.Locale.US).endsWith(".gguf")) continue;
            if (n.toLowerCase(java.util.Locale.US).contains("mmproj")) continue;
            if (isDownloading(n)) continue;
            out.add(f);
        }
        return out;
    }

    public File file(String name) {
        return new File(dir(), name);
    }

    public boolean has(String name) {
        File f = file(name);
        return f.isFile() && f.length() > 0 && !isDownloading(name);
    }

    /** Reads GGUF metadata (cached). Call off the main thread. */
    public synchronized GgufInfo info(File f) throws IOException {
        String key = f.getAbsolutePath() + ":" + f.length() + ":" + f.lastModified();
        GgufInfo i = infoCache.get(key);
        if (i == null) {
            i = GgufReader.read(f);
            infoCache.put(key, i);
        }
        return i;
    }

    public synchronized GgufInfo cachedInfo(File f) {
        return infoCache.get(f.getAbsolutePath() + ":" + f.length() + ":" + f.lastModified());
    }

    // ---- downloads --------------------------------------------------------------------------

    public long startDownload(String url, String fileName, String title) throws IOException {
        if (ctx.getExternalFilesDir("models") == null) throw new IOException("Shared storage not available");
        if (isDownloading(fileName)) return prefs.downloadId(fileName);
        File target = file(fileName);
        if (target.exists()) target.delete();
        DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
        r.setTitle(title);
        r.setDescription("LocalMind model download");
        r.setDestinationInExternalFilesDir(ctx, "models", fileName);
        r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        r.setAllowedOverMetered(true);
        r.setAllowedOverRoaming(true);
        r.addRequestHeader("User-Agent", "LocalMind-Android/1.0");
        String token = prefs.hfToken();
        if (!token.isEmpty() && url.startsWith("https://huggingface.co/")) {
            r.addRequestHeader("Authorization", "Bearer " + token);
        }
        long id = dm.enqueue(r);
        prefs.downloadId(fileName, id);
        return id;
    }

    public static final class Progress {
        public int status; // DownloadManager.STATUS_*
        public long done;
        public long total;
        public int reason;
        public String error;

        public float fraction() {
            return total > 0 ? (float) done / total : 0f;
        }
    }

    public boolean isDownloading(String fileName) {
        long id = prefs.downloadId(fileName);
        if (id < 0) return false;
        Progress p = query(id);
        return p != null && (p.status == DownloadManager.STATUS_PENDING || p.status == DownloadManager.STATUS_RUNNING
                || p.status == DownloadManager.STATUS_PAUSED);
    }

    /** Current progress, or null if no download is tracked. Finalizes finished downloads. */
    public Progress progress(String fileName) {
        long id = prefs.downloadId(fileName);
        if (id < 0) return null;
        Progress p = query(id);
        if (p == null) {
            prefs.downloadId(fileName, -1);
            return null;
        }
        if (p.status == DownloadManager.STATUS_SUCCESSFUL) {
            prefs.downloadId(fileName, -1);
            File f = file(fileName);
            if (!looksLikeGguf(f)) {
                f.delete();
                p.status = DownloadManager.STATUS_FAILED;
                p.error = "Downloaded file is not a GGUF (gated repo or network error page)";
            }
        } else if (p.status == DownloadManager.STATUS_FAILED) {
            prefs.downloadId(fileName, -1);
            p.error = failureText(p.reason);
            dm.remove(id);
        }
        return p;
    }

    public void cancel(String fileName) {
        long id = prefs.downloadId(fileName);
        if (id >= 0) dm.remove(id);
        prefs.downloadId(fileName, -1);
        file(fileName).delete();
    }

    private Progress query(long id) {
        try (Cursor c = dm.query(new DownloadManager.Query().setFilterById(id))) {
            if (c == null || !c.moveToFirst()) return null;
            Progress p = new Progress();
            p.status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            p.done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
            p.total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES));
            p.reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
            return p;
        }
    }

    private static String failureText(int reason) {
        switch (reason) {
            case DownloadManager.ERROR_INSUFFICIENT_SPACE: return "Not enough storage space";
            case DownloadManager.ERROR_HTTP_DATA_ERROR: return "Network error while downloading";
            case DownloadManager.ERROR_TOO_MANY_REDIRECTS: return "Too many redirects";
            case DownloadManager.ERROR_CANNOT_RESUME: return "Download could not resume, try again";
            case 401: case 403: return "Access denied: gated repo, add your HF token in Device settings";
            case 404: return "File not found on Hugging Face (404)";
            default: return "Download failed (code " + reason + ")";
        }
    }

    // ---- import -----------------------------------------------------------------------------

    public interface CopyProgress {
        void onProgress(long done, long total);
    }

    /** Copies a user-picked GGUF (Storage Access Framework URI) into the models folder. */
    public File importUri(Uri uri, CopyProgress cb) throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        String name = "imported.gguf";
        long size = -1;
        try (Cursor c = cr.query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && c.getString(ni) != null) name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si);
            }
        }
        name = name.replaceAll("[^A-Za-z0-9._-]", "_");
        if (!name.toLowerCase(java.util.Locale.US).endsWith(".gguf")) name = name + ".gguf";
        try (InputStream check = cr.openInputStream(uri)) {
            if (check == null || !GgufReader.isGguf(check)) throw new IOException("That file is not a GGUF model");
        }
        File target = file(name);
        int n = 1;
        while (target.exists()) target = file(name.replace(".gguf", "-" + (n++) + ".gguf"));
        File part = new File(dir(), "." + target.getName() + ".part");
        if (dir().getUsableSpace() < size + 64L * 1024 * 1024) throw new IOException("Not enough free storage");
        try (InputStream in = new BufferedInputStream(cr.openInputStream(uri), 1 << 20);
             OutputStream out = new FileOutputStream(part)) {
            byte[] b = new byte[1 << 20];
            long done = 0, lastReport = 0;
            int r;
            while ((r = in.read(b)) > 0) {
                out.write(b, 0, r);
                done += r;
                if (cb != null && done - lastReport > (8 << 20)) {
                    cb.onProgress(done, size);
                    lastReport = done;
                }
            }
        } catch (IOException e) {
            part.delete();
            throw e;
        }
        if (!part.renameTo(target)) {
            part.delete();
            throw new IOException("Could not save the model file");
        }
        return target;
    }

    public void delete(File f) {
        f.delete();
        File mm = mmprojFile(f);
        if (mm.exists()) mm.delete();
    }

    // ---- multimodal adapters (mmproj) -------------------------------------------------------

    /** Paired adapter lives next to the model as "<model stem>.mmproj.gguf". */
    public static String mmprojName(String modelFileName) {
        String stem = modelFileName.toLowerCase(java.util.Locale.US).endsWith(".gguf")
                ? modelFileName.substring(0, modelFileName.length() - 5) : modelFileName;
        return stem + ".mmproj.gguf";
    }

    public File mmprojFile(File model) {
        return new File(model.getParentFile(), mmprojName(model.getName()));
    }

    /** The adapter for this model if it is fully on the phone, else null. */
    public File mmprojFor(File model) {
        File f = mmprojFile(model);
        return f.isFile() && f.length() > 0 && !isDownloading(f.getName()) ? f : null;
    }

    public static final class Caps {
        public boolean vision;
        public boolean audio;
        public long adapterSize;

        public String label() {
            StringBuilder sb = new StringBuilder("📝 Text & documents");
            if (vision) sb.append(" · 🖼 Images");
            if (audio) sb.append(" · 🎧 Audio");
            return sb.toString();
        }

        public String icons() {
            return "📝" + (vision ? " 🖼" : "") + (audio ? " 🎧" : "");
        }
    }

    /** What the model can read once loaded, judged from its adapter's header. Off the main thread. */
    public Caps caps(File model) {
        Caps c = new Caps();
        File mm = mmprojFor(model);
        if (mm == null) return c;
        c.adapterSize = mm.length();
        try {
            GgufInfo gi = info(mm);
            c.vision = gi.clipVision;
            c.audio = gi.clipAudio;
        } catch (IOException e) {
            c.vision = true; // unreadable header: let the engine decide
        }
        return c;
    }

    /** Pairs an imported adapter file with a model (moves it into place). */
    public void pairAdapter(File adapter, File model) throws IOException {
        File target = mmprojFile(model);
        if (target.exists()) target.delete();
        if (!adapter.renameTo(target)) throw new IOException("Could not attach the adapter");
    }

    /** True for GGUF files that are multimodal adapters (general.architecture = clip). */
    public boolean isAdapter(File f) {
        try {
            return info(f).isMmproj();
        } catch (IOException e) {
            return false;
        }
    }

    public long freeSpace() {
        return dir().getUsableSpace();
    }

    private static boolean looksLikeGguf(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return GgufReader.isGguf(in);
        } catch (IOException e) {
            return false;
        }
    }
}
