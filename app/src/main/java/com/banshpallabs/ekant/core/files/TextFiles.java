package com.banshpallabs.ekant.core.files;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Plain-text detection and decoding for code, logs, CSV, JSON, Markdown, HTML and friends. */
public final class TextFiles {
    private TextFiles() {}

    private static final Set<String> TEXT_EXT = new HashSet<>(Arrays.asList(
            "txt", "md", "markdown", "rst", "csv", "tsv", "json", "jsonl", "ndjson", "xml", "yaml", "yml", "toml",
            "ini", "cfg", "conf", "env", "properties", "log", "sql", "html", "htm", "css", "scss", "js", "mjs", "cjs",
            "ts", "tsx", "jsx", "py", "java", "kt", "kts", "gradle", "c", "h", "cc", "cpp", "hpp", "cs", "go", "rs",
            "rb", "php", "swift", "m", "mm", "sh", "bash", "zsh", "ps1", "bat", "cmd", "lua", "pl", "r", "dart",
            "scala", "groovy", "vue", "svelte", "tex", "bib", "srt", "vtt", "diff", "patch", "dockerfile", "makefile",
            "proto", "graphql", "gql", "nginx", "service", "rtf", "eml", "ics", "vcf", "har", "pem", "crt", "asc"));

    public static String ext(String name) {
        String n = name.toLowerCase(Locale.US);
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        if (n.equals("dockerfile") || n.equals("makefile")) return n;
        int dot = n.lastIndexOf('.');
        return dot >= 0 ? n.substring(dot + 1) : "";
    }

    public static boolean isTextName(String name, String mime) {
        if (mime != null && (mime.startsWith("text/") || mime.equals("application/json") || mime.equals("application/xml")
                || mime.equals("application/javascript") || mime.equals("application/x-sh") || mime.endsWith("+json")
                || mime.endsWith("+xml"))) return true;
        return TEXT_EXT.contains(ext(name));
    }

    /** True if the bytes look like text (valid UTF-8 or mostly printable single-byte text). */
    public static boolean looksLikeText(byte[] b) {
        int n = Math.min(b.length, 64 * 1024);
        if (n == 0) return true;
        int bad = 0;
        for (int i = 0; i < n; i++) {
            int c = b[i] & 0xff;
            if (c == 0) return false;
            if (c < 9 || (c > 13 && c < 32 && c != 27)) bad++;
        }
        return bad * 100 / n < 2;
    }

    /** Decodes as UTF-8 (with BOM handling), falling back to Windows-1252. */
    public static String decode(byte[] b) {
        int off = 0;
        if (b.length >= 3 && (b[0] & 0xff) == 0xEF && (b[1] & 0xff) == 0xBB && (b[2] & 0xff) == 0xBF) off = 3;
        if (b.length >= 2 && (b[0] & 0xff) == 0xFF && (b[1] & 0xff) == 0xFE) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        if (b.length >= 2 && (b[0] & 0xff) == 0xFE && (b[1] & 0xff) == 0xFF) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        CharsetDecoder d = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT);
        try {
            CharBuffer cb = d.decode(ByteBuffer.wrap(b, off, b.length - off));
            return cb.toString();
        } catch (CharacterCodingException e) {
            return new String(b, off, b.length - off, java.nio.charset.Charset.forName("windows-1252"));
        }
    }

    /** Strips tags from HTML so the model gets readable text instead of markup. */
    public static String htmlToText(String html) {
        String s = html.replaceAll("(?is)<(script|style|noscript|svg)[^>]*>.*?</\\1>", " ")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(p|div|li|tr|h[1-6]|section|article|header|footer|table)>", "\n")
                .replaceAll("(?i)<li[^>]*>", "• ")
                .replaceAll("(?s)<[^>]+>", " ");
        return PdfText.clean(OfficeText.unescape(s.replace("&nbsp;", " ")));
    }

    /** Language hint for code fences. */
    public static String fenceLang(String name) {
        String e = ext(name);
        switch (e) {
            case "py": return "python";
            case "js": case "mjs": case "cjs": return "javascript";
            case "ts": case "tsx": return "typescript";
            case "kt": case "kts": return "kotlin";
            case "rs": return "rust";
            case "rb": return "ruby";
            case "sh": case "bash": case "zsh": return "bash";
            case "yml": return "yaml";
            case "md": case "markdown": case "txt": case "log": case "csv": case "tsv": return "";
            default: return e;
        }
    }
}
