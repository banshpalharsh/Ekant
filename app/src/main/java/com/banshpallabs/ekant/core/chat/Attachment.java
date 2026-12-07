package com.banshpallabs.ekant.core.chat;

import org.json.JSONException;
import org.json.JSONObject;

/** A file attached to a user message. The payload lives in a file inside the chat's folder. */
public final class Attachment {
    public enum Kind { TEXT, IMAGE, AUDIO }

    public Kind kind = Kind.TEXT;
    public String name = "file";
    public String mime = "";
    /** Payload file name inside the chat folder (text as UTF-8 .txt, image as .jpg, audio as-is). */
    public String file;
    /** Notes produced by "read in parts" (or a truncated copy); used instead of the full text. */
    public String digestFile;
    public String docKind = "";
    public int pages;
    public int tokens;
    public long bytes;
    public String note = "";
    public String audioFormat = "wav";

    /** Not persisted: payload kept in memory before the chat is saved. */
    public transient String pendingText;
    public transient byte[] pendingBytes;

    public String icon() {
        switch (kind) {
            case IMAGE: return "🖼";
            case AUDIO: return "🎧";
            default:
                String n = name.toLowerCase(java.util.Locale.US);
                if (n.endsWith(".pdf")) return "📕";
                if (n.endsWith(".xlsx") || n.endsWith(".csv") || n.endsWith(".ods") || n.endsWith(".tsv")) return "📊";
                if (n.endsWith(".pptx") || n.endsWith(".odp")) return "📽";
                return "📄";
        }
    }

    public String subtitle() {
        StringBuilder sb = new StringBuilder();
        if (kind == Kind.TEXT) {
            if (!docKind.isEmpty()) sb.append(docKind);
            if (pages > 0) sb.append(sb.length() > 0 ? " · " : "").append(pages).append(docKind.startsWith("PowerPoint") ? " slides" : docKind.startsWith("Excel") ? " sheets" : " pages");
            if (tokens > 0) sb.append(sb.length() > 0 ? " · " : "").append("~").append(compactTokens(tokens)).append(" tokens");
        } else if (kind == Kind.IMAGE) {
            sb.append("Image");
        } else {
            sb.append("Audio · ").append(audioFormat);
        }
        if (!note.isEmpty()) sb.append(" · ").append(note);
        return sb.toString();
    }

    public static String compactTokens(int t) {
        return t >= 1000 ? String.format(java.util.Locale.US, "%.1fK", t / 1000.0) : String.valueOf(t);
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject();
        o.put("kind", kind.name());
        o.put("name", name);
        o.put("mime", mime);
        o.put("file", file);
        if (digestFile != null) o.put("digest", digestFile);
        o.put("docKind", docKind);
        o.put("pages", pages);
        o.put("tokens", tokens);
        o.put("bytes", bytes);
        o.put("note", note);
        o.put("audioFormat", audioFormat);
        return o;
    }

    public static Attachment fromJson(JSONObject o) {
        Attachment a = new Attachment();
        try {
            a.kind = Kind.valueOf(o.optString("kind", "TEXT"));
        } catch (IllegalArgumentException e) {
            a.kind = Kind.TEXT;
        }
        a.name = o.optString("name", "file");
        a.mime = o.optString("mime", "");
        a.file = o.has("file") && !o.isNull("file") ? o.optString("file") : null;
        a.digestFile = o.has("digest") && !o.isNull("digest") ? o.optString("digest") : null;
        a.docKind = o.optString("docKind", "");
        a.pages = o.optInt("pages");
        a.tokens = o.optInt("tokens");
        a.bytes = o.optLong("bytes");
        a.note = o.optString("note", "");
        a.audioFormat = o.optString("audioFormat", "wav");
        return a;
    }
}
