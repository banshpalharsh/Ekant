package dev.banshpal.localmind;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.pdf.PdfRenderer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import dev.banshpal.localmind.core.MemoryPlanner;
import dev.banshpal.localmind.core.chat.Attachment;
import dev.banshpal.localmind.core.chat.ChatSession;
import dev.banshpal.localmind.core.files.DocumentReader;
import dev.banshpal.localmind.core.files.OfficeText;
import dev.banshpal.localmind.core.files.TextFiles;

/** Turns a picked/shared file into chat attachments. Runs off the main thread. */
public final class FileIngest {
    private FileIngest() {}

    public static final long MAX_DOC = 80L * 1024 * 1024;
    public static final long MAX_IMAGE = 40L * 1024 * 1024;
    public static final long MAX_AUDIO = 25L * 1024 * 1024;
    public static final int MAX_TEXT_CHARS = 3_000_000;
    public static final int IMAGE_MAX_SIDE = 1024;
    public static final int SCANNED_PAGES = 6;

    /** Thrown when the file needs a capability the loaded model lacks. */
    public static final class NeedsModelException extends IOException {
        public final String needs; // "vision" | "audio"

        NeedsModelException(String needs, String msg) {
            super(msg);
            this.needs = needs;
        }
    }

    public static final class Meta {
        public String name = "file";
        public String mime;
        public long size = -1;
    }

    public static Meta meta(Context ctx, Uri uri) {
        Meta m = new Meta();
        ContentResolver cr = ctx.getContentResolver();
        m.mime = cr.getType(uri);
        try (Cursor c = cr.query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && c.getString(ni) != null) m.name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) m.size = c.getLong(si);
            }
        } catch (Exception ignored) {
        }
        if ("file".equals(m.name) && uri.getLastPathSegment() != null) m.name = uri.getLastPathSegment();
        return m;
    }

    /**
     * @param pdfPassword null/empty for none
     * @return one attachment, or several page images for a scanned PDF
     */
    public static List<Attachment> ingest(Context ctx, Uri uri, boolean vision, boolean audio, String pdfPassword) throws IOException {
        Meta m = meta(ctx, uri);
        List<Attachment> out = new ArrayList<>();
        if (DocumentReader.isImage(m.name, m.mime)) {
            if (!vision) throw new NeedsModelException("vision", "\"" + m.name + "\" is an image. Load a vision model (SmolVLM, LFM2-VL, Qwen3-VL or Gemma with its image adapter) to send images.");
            out.add(image(ctx, uri, m));
            return out;
        }
        if (DocumentReader.isAudio(m.name, m.mime)) {
            if (!DocumentReader.isSupportedAudio(m.name, m.mime)) {
                throw new IOException("\"" + m.name + "\" is " + TextFiles.ext(m.name).toUpperCase(Locale.US)
                        + " audio. The engine reads WAV, MP3 and FLAC. Convert it first (most recorder apps can save WAV).");
            }
            if (!audio) throw new NeedsModelException("audio", "\"" + m.name + "\" is audio. Load an audio model (Ultravox) to send audio.");
            Attachment a = new Attachment();
            a.kind = Attachment.Kind.AUDIO;
            a.name = m.name;
            a.mime = m.mime == null ? "" : m.mime;
            a.pendingBytes = read(ctx, uri, MAX_AUDIO);
            a.bytes = a.pendingBytes.length;
            String e = TextFiles.ext(m.name);
            a.audioFormat = e.equals("mp3") || "audio/mpeg".equals(m.mime) ? "mp3" : e.equals("flac") ? "flac" : "wav";
            a.tokens = 0;
            out.add(a);
            return out;
        }
        byte[] data = read(ctx, uri, MAX_DOC);
        DocumentReader.Doc d = DocumentReader.read(m.name, m.mime, data, pdfPassword == null ? "" : pdfPassword);
        if (d.scanned) {
            if (!vision) {
                throw new NeedsModelException("vision", "\"" + m.name + "\" is a scanned PDF (pictures of pages, no text). Load a vision model such as Qwen3-VL 2B to read it page by page.");
            }
            out.addAll(pdfPages(ctx, uri, m.name, d.pages));
            return out;
        }
        String text = d.text.trim();
        if (text.isEmpty()) throw new IOException("No readable text found in \"" + m.name + "\"");
        Attachment a = new Attachment();
        a.kind = Attachment.Kind.TEXT;
        a.name = m.name;
        a.mime = m.mime == null ? "" : m.mime;
        a.docKind = d.kind;
        a.pages = d.pages;
        a.bytes = data.length;
        if (text.length() > MAX_TEXT_CHARS) {
            text = text.substring(0, MAX_TEXT_CHARS);
            a.note = "cut to the first " + (MAX_TEXT_CHARS / 1000) + "K characters";
        }
        if ("Code".equals(d.kind)) {
            String lang = TextFiles.fenceLang(m.name);
            text = "```" + lang + "\n" + text + "\n```";
        }
        a.pendingText = text;
        a.tokens = MemoryPlanner.estimateTokens(text);
        out.add(a);
        return out;
    }

    /** Pasted text that is too long for the composer becomes a file attachment (like desktop AI apps). */
    public static Attachment pasted(String text) {
        Attachment a = new Attachment();
        a.kind = Attachment.Kind.TEXT;
        a.name = "Pasted text.txt";
        a.docKind = "Pasted text";
        a.pendingText = text;
        a.tokens = MemoryPlanner.estimateTokens(text);
        a.bytes = text.length();
        return a;
    }

    // ---- images ------------------------------------------------------------------------------

    private static Attachment image(Context ctx, Uri uri, Meta m) throws IOException {
        byte[] raw = read(ctx, uri, MAX_IMAGE);
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
        if (bounds.outWidth <= 0) throw new IOException("Could not read the image \"" + m.name + "\"");
        int sample = 1;
        while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= IMAGE_MAX_SIDE) sample *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
        if (bmp == null) throw new IOException("Could not decode the image \"" + m.name + "\"");
        int rotation = 0;
        try {
            ExifInterface exif = new ExifInterface(new java.io.ByteArrayInputStream(raw));
            int or = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            rotation = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180
                    : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        } catch (Exception ignored) {
        }
        Attachment a = new Attachment();
        a.kind = Attachment.Kind.IMAGE;
        a.name = m.name;
        a.mime = "image/jpeg";
        a.pendingBytes = toJpeg(scale(bmp, rotation));
        a.bytes = a.pendingBytes.length;
        a.tokens = ChatSession.IMAGE_TOKENS;
        return a;
    }

    private static Bitmap scale(Bitmap src, int rotation) {
        int w = src.getWidth(), h = src.getHeight();
        float s = Math.min(1f, IMAGE_MAX_SIDE / (float) Math.max(w, h));
        Matrix mx = new Matrix();
        mx.postScale(s, s);
        if (rotation != 0) mx.postRotate(rotation);
        if (s == 1f && rotation == 0) return src;
        Bitmap out = Bitmap.createBitmap(src, 0, 0, w, h, mx, true);
        if (out != src) src.recycle();
        return out;
    }

    private static byte[] toJpeg(Bitmap b) {
        Bitmap flat = b;
        if (b.hasAlpha()) { // transparent PNGs: put on white so the model doesn't see black
            flat = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(flat);
            c.drawColor(Color.WHITE);
            c.drawBitmap(b, 0, 0, null);
            b.recycle();
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        flat.compress(Bitmap.CompressFormat.JPEG, 88, bos);
        flat.recycle();
        return bos.toByteArray();
    }

    // ---- scanned PDFs --------------------------------------------------------------------------

    private static List<Attachment> pdfPages(Context ctx, Uri uri, String name, int pages) throws IOException {
        List<Attachment> out = new ArrayList<>();
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) throw new IOException("Could not open the PDF");
            PdfRenderer r;
            try {
                r = new PdfRenderer(pfd);
            } catch (SecurityException e) {
                throw new IOException("This scanned PDF is password protected; Android cannot render it.");
            }
            try {
                int n = Math.min(r.getPageCount(), SCANNED_PAGES);
                for (int i = 0; i < n; i++) {
                    try (PdfRenderer.Page p = r.openPage(i)) {
                        float s = IMAGE_MAX_SIDE / (float) Math.max(p.getWidth(), p.getHeight());
                        int w = Math.max(1, Math.round(p.getWidth() * s)), h = Math.max(1, Math.round(p.getHeight() * s));
                        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                        bmp.eraseColor(Color.WHITE);
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        Attachment a = new Attachment();
                        a.kind = Attachment.Kind.IMAGE;
                        a.name = name + " — page " + (i + 1);
                        a.mime = "image/jpeg";
                        Bitmap opaque = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
                        new Canvas(opaque).drawBitmap(bmp, 0, 0, null);
                        bmp.recycle();
                        a.pendingBytes = toJpeg(opaque);
                        a.bytes = a.pendingBytes.length;
                        a.tokens = ChatSession.IMAGE_TOKENS;
                        if (i == 0 && r.getPageCount() > n) a.note = "first " + n + " of " + r.getPageCount() + " pages";
                        out.add(a);
                    }
                }
            } finally {
                r.close();
            }
        }
        return out;
    }

    // ---- io ------------------------------------------------------------------------------------

    static byte[] read(Context ctx, Uri uri, long max) throws IOException {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("Could not open the file");
            return OfficeText.readAll(in, max);
        }
    }

    public static boolean isOfficeOrDoc(String name) {
        return OfficeText.isOfficeName(name) || name.toLowerCase(Locale.US).endsWith(".pdf");
    }
}
