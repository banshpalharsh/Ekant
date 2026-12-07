package dev.banshpal.localmind.core.files;

import java.io.IOException;
import java.util.Locale;

/** One entry point: bytes + file name + MIME type -> plain text for the model. Pure Java. */
public final class DocumentReader {
    private DocumentReader() {}

    public static final class Doc {
        public String kind;      // "PDF", "Word document", "Code", ...
        public String text = "";
        public int pages;        // pages / slides / sheets, 0 when not applicable
        public boolean scanned;  // PDF with no text layer
    }

    public static boolean isPdf(String name, String mime) {
        return "application/pdf".equals(mime) || name.toLowerCase(Locale.US).endsWith(".pdf");
    }

    public static boolean isImage(String name, String mime) {
        if (mime != null && mime.startsWith("image/")) return true;
        String e = TextFiles.ext(name);
        return e.equals("jpg") || e.equals("jpeg") || e.equals("png") || e.equals("webp") || e.equals("gif")
                || e.equals("bmp") || e.equals("heic") || e.equals("heif");
    }

    /** Audio formats llama.cpp's mtmd decoder accepts (miniaudio: wav, mp3, flac). */
    public static boolean isSupportedAudio(String name, String mime) {
        String e = TextFiles.ext(name);
        return e.equals("wav") || e.equals("mp3") || e.equals("flac")
                || "audio/wav".equals(mime) || "audio/x-wav".equals(mime) || "audio/mpeg".equals(mime)
                || "audio/mp3".equals(mime) || "audio/flac".equals(mime);
    }

    public static boolean isAudio(String name, String mime) {
        if (mime != null && mime.startsWith("audio/")) return true;
        String e = TextFiles.ext(name);
        return isSupportedAudio(name, mime) || e.equals("m4a") || e.equals("aac") || e.equals("ogg") || e.equals("opus") || e.equals("amr");
    }

    public static Doc read(String name, String mime, byte[] data, String pdfPassword) throws IOException {
        Doc d = new Doc();
        if (isPdf(name, mime)) {
            PdfText.Result r = PdfText.extract(data, pdfPassword);
            d.kind = "PDF";
            d.text = r.text;
            d.pages = r.pages;
            String letters = r.text.replaceAll("\\[Page \\d+\\]", "").replaceAll("\\s+", "");
            d.scanned = r.pages > 0 && letters.length() < 20L * r.pages;
            return d;
        }
        if (OfficeText.isOfficeName(name) || (mime != null && (mime.contains("officedocument") || mime.contains("opendocument")))) {
            OfficeText.Result r = OfficeText.extract(data, name);
            d.kind = r.kind;
            d.text = r.text;
            d.pages = r.pages;
            return d;
        }
        String e = TextFiles.ext(name);
        if (TextFiles.isTextName(name, mime) || TextFiles.looksLikeText(data)) {
            String t = TextFiles.decode(data);
            if (e.equals("html") || e.equals("htm") || "text/html".equals(mime)) {
                d.kind = "Web page";
                d.text = TextFiles.htmlToText(t);
            } else if (e.equals("rtf")) {
                d.kind = "Rich text";
                d.text = rtfToText(t);
            } else {
                d.kind = kindFor(e);
                d.text = t.replace("\r\n", "\n");
            }
            return d;
        }
        if (e.equals("doc") || e.equals("ppt") || e.equals("xls")) {
            throw new IOException("Old binary Office files (." + e + ") are not supported. Save it as ." + e + "x and try again.");
        }
        throw new IOException("This file type can't be read as text (" + (mime == null ? e : mime) + ")");
    }

    private static String kindFor(String e) {
        switch (e) {
            case "csv": case "tsv": return "Table";
            case "json": case "jsonl": case "ndjson": case "xml": case "yaml": case "yml": case "toml": return "Data";
            case "md": case "markdown": case "txt": case "rst": return "Text";
            case "log": return "Log";
            case "srt": case "vtt": return "Subtitles";
            default: return "Code";
        }
    }

    /** Very small RTF stripper: drops control words and groups like fonttbl/colortbl. */
    static String rtfToText(String rtf) {
        String s = rtf.replaceAll("(?s)\\{\\\\(fonttbl|colortbl|stylesheet|info|\\*)[^{}]*(\\{[^{}]*\\}[^{}]*)*\\}", "");
        s = s.replaceAll("\\\\par[d]?\\b ?", "\n").replaceAll("\\\\line\\b ?", "\n").replaceAll("\\\\tab\\b ?", "\t");
        StringBuilder sb = new StringBuilder();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\\\'([0-9a-fA-F]{2})").matcher(s);
        int last = 0;
        while (m.find()) {
            sb.append(s, last, m.start());
            sb.append(new String(new byte[]{(byte) Integer.parseInt(m.group(1), 16)}, java.nio.charset.Charset.forName("windows-1252")));
            last = m.end();
        }
        sb.append(s.substring(last));
        s = sb.toString().replaceAll("\\\\u(-?\\d+)\\??", "").replaceAll("\\\\[a-zA-Z]+-?\\d* ?", "").replace("{", "").replace("}", "");
        return PdfText.clean(s);
    }
}
