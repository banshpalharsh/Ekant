package dev.banshpal.localmind.core.files;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Text from Office Open XML (docx, pptx, xlsx) and OpenDocument (odt, odp, ods) files.
 * These are ZIP archives of XML; the text lives in a few well-known parts.
 */
public final class OfficeText {
    private OfficeText() {}

    public static final class Result {
        public String text = "";
        public int pages; // slides for pptx, sheets for xlsx, 0 otherwise
        public String kind = "";
    }

    private static final long MAX_PART = 64L * 1024 * 1024;

    public static boolean isOfficeName(String name) {
        String n = name.toLowerCase(java.util.Locale.US);
        return n.endsWith(".docx") || n.endsWith(".pptx") || n.endsWith(".xlsx") || n.endsWith(".odt")
                || n.endsWith(".odp") || n.endsWith(".ods") || n.endsWith(".docm") || n.endsWith(".xlsm");
    }

    public static Result extract(byte[] zip, String fileName) throws IOException {
        Map<String, byte[]> parts = unzip(zip);
        Result r = new Result();
        if (parts.containsKey("word/document.xml")) {
            r.kind = "Word document";
            StringBuilder sb = new StringBuilder(docx(parts.get("word/document.xml")));
            for (Map.Entry<String, byte[]> e : parts.entrySet()) {
                String k = e.getKey();
                if (k.matches("word/(footnotes|endnotes)\\.xml")) {
                    String t = docx(e.getValue()).trim();
                    if (!t.isEmpty()) sb.append("\n\n[").append(k.contains("foot") ? "Footnotes" : "Endnotes").append("]\n").append(t);
                }
            }
            r.text = sb.toString();
        } else if (hasPrefix(parts, "ppt/slides/slide")) {
            r.kind = "PowerPoint";
            TreeMap<Integer, String> slides = new TreeMap<>();
            for (Map.Entry<String, byte[]> e : parts.entrySet()) {
                Matcher m = Pattern.compile("ppt/slides/slide(\\d+)\\.xml").matcher(e.getKey());
                if (m.matches()) slides.put(Integer.parseInt(m.group(1)), drawingText(e.getValue()));
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Integer, String> s : slides.entrySet()) {
                sb.append(sb.length() == 0 ? "" : "\n\n").append("[Slide ").append(s.getKey()).append("]\n").append(s.getValue().trim());
                byte[] notes = parts.get("ppt/notesSlides/notesSlide" + s.getKey() + ".xml");
                if (notes != null) {
                    String nt = drawingText(notes).trim().replaceAll("^\\d+$", "");
                    if (!nt.isEmpty()) sb.append("\nNotes: ").append(nt);
                }
            }
            r.pages = slides.size();
            r.text = sb.toString();
        } else if (parts.containsKey("xl/workbook.xml")) {
            r.kind = "Excel workbook";
            List<String> shared = sharedStrings(parts.get("xl/sharedStrings.xml"));
            List<String> names = sheetNames(parts.get("xl/workbook.xml"));
            TreeMap<Integer, byte[]> sheets = new TreeMap<>();
            for (Map.Entry<String, byte[]> e : parts.entrySet()) {
                Matcher m = Pattern.compile("xl/worksheets/sheet(\\d+)\\.xml").matcher(e.getKey());
                if (m.matches()) sheets.put(Integer.parseInt(m.group(1)), e.getValue());
            }
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<Integer, byte[]> s : sheets.entrySet()) {
                int idx = s.getKey() - 1;
                String title = idx >= 0 && idx < names.size() ? names.get(idx) : "Sheet " + s.getKey();
                sb.append(sb.length() == 0 ? "" : "\n\n").append("[Sheet: ").append(title).append("]\n").append(sheet(s.getValue(), shared));
            }
            r.pages = sheets.size();
            r.text = sb.toString();
        } else if (parts.containsKey("content.xml")) {
            String n = fileName.toLowerCase(java.util.Locale.US);
            r.kind = n.endsWith(".ods") ? "Spreadsheet" : n.endsWith(".odp") ? "Presentation" : "Document";
            r.text = odf(parts.get("content.xml"));
        } else {
            throw new IOException("Unrecognized Office file");
        }
        r.text = PdfText.clean(r.text);
        return r;
    }

    private static boolean hasPrefix(Map<String, byte[]> parts, String p) {
        for (String k : parts.keySet()) if (k.startsWith(p)) return true;
        return false;
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> out = new TreeMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            byte[] buf = new byte[65536];
            int count = 0;
            while ((e = z.getNextEntry()) != null) {
                if (++count > 5000) break;
                String n = e.getName();
                if (e.isDirectory() || !n.endsWith(".xml")) continue;
                if (!(n.startsWith("word/") || n.startsWith("ppt/slides/") || n.startsWith("ppt/notesSlides/")
                        || n.startsWith("xl/") || n.equals("content.xml"))) continue;
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                int r;
                while ((r = z.read(buf)) > 0) {
                    b.write(buf, 0, r);
                    if (b.size() > MAX_PART) throw new IOException("Office part too large");
                }
                out.put(n, b.toByteArray());
            }
        }
        if (out.isEmpty()) throw new IOException("Not an Office document (no XML parts)");
        return out;
    }

    // ---- minimal XML walker ---------------------------------------------------------------------

    private interface TagHandler {
        /** @param name tag name with prefix, e.g. "w:t"; closing tags start with '/' */
        void tag(String name, String attrs, boolean selfClosing);

        void text(String text);
    }

    private static void walk(byte[] xml, TagHandler h) {
        String s = new String(xml, StandardCharsets.UTF_8);
        int i = 0, n = s.length();
        while (i < n) {
            int lt = s.indexOf('<', i);
            if (lt < 0) {
                h.text(unescape(s.substring(i)));
                break;
            }
            if (lt > i) h.text(unescape(s.substring(i, lt)));
            if (s.startsWith("<!--", lt)) {
                int e = s.indexOf("-->", lt);
                i = e < 0 ? n : e + 3;
                continue;
            }
            if (s.startsWith("<![CDATA[", lt)) {
                int e = s.indexOf("]]>", lt);
                h.text(s.substring(lt + 9, e < 0 ? n : e));
                i = e < 0 ? n : e + 3;
                continue;
            }
            int gt = s.indexOf('>', lt);
            if (gt < 0) break;
            String inner = s.substring(lt + 1, gt);
            i = gt + 1;
            if (inner.startsWith("?") || inner.startsWith("!")) continue;
            boolean self = inner.endsWith("/");
            if (self) inner = inner.substring(0, inner.length() - 1);
            int sp = 0;
            while (sp < inner.length() && !Character.isWhitespace(inner.charAt(sp))) sp++;
            h.tag(inner.substring(0, sp), inner.substring(sp), self);
        }
    }

    static String unescape(String s) {
        if (s.indexOf('&') < 0) return s;
        StringBuilder sb = new StringBuilder(s.length());
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '&') {
                int semi = s.indexOf(';', i);
                if (semi > i && semi - i < 10) {
                    String ent = s.substring(i + 1, semi);
                    String rep = null;
                    switch (ent) {
                        case "amp": rep = "&"; break;
                        case "lt": rep = "<"; break;
                        case "gt": rep = ">"; break;
                        case "quot": rep = "\""; break;
                        case "apos": rep = "'"; break;
                        default:
                            try {
                                if (ent.startsWith("#x")) rep = new String(Character.toChars(Integer.parseInt(ent.substring(2), 16)));
                                else if (ent.startsWith("#")) rep = new String(Character.toChars(Integer.parseInt(ent.substring(1))));
                            } catch (IllegalArgumentException ignored) {
                            }
                    }
                    if (rep != null) {
                        sb.append(rep);
                        i = semi + 1;
                        continue;
                    }
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    private static String attr(String attrs, String name) {
        Matcher m = Pattern.compile("(?:^|\\s)" + Pattern.quote(name) + "\\s*=\\s*\"([^\"]*)\"").matcher(attrs);
        return m.find() ? unescape(m.group(1)) : null;
    }

    // ---- formats --------------------------------------------------------------------------------

    private static String docx(byte[] xml) {
        StringBuilder sb = new StringBuilder();
        boolean[] inText = {false};
        walk(xml, new TagHandler() {
            public void tag(String name, String attrs, boolean self) {
                switch (name) {
                    case "w:t": inText[0] = !self; break;
                    case "/w:t": inText[0] = false; break;
                    case "w:tab": sb.append('\t'); break;
                    case "w:br": case "w:cr": sb.append('\n'); break;
                    case "/w:p": sb.append('\n'); break;
                    case "/w:tc": sb.append(" | "); break;
                    case "/w:tr": sb.append('\n'); break;
                    default: break;
                }
            }

            public void text(String t) {
                if (inText[0]) sb.append(t);
            }
        });
        return sb.toString();
    }

    private static String drawingText(byte[] xml) {
        StringBuilder sb = new StringBuilder();
        boolean[] inText = {false};
        walk(xml, new TagHandler() {
            public void tag(String name, String attrs, boolean self) {
                switch (name) {
                    case "a:t": inText[0] = !self; break;
                    case "/a:t": inText[0] = false; break;
                    case "a:br": sb.append('\n'); break;
                    case "/a:p": sb.append('\n'); break;
                    case "/a:tc": sb.append(" | "); break;
                    default: break;
                }
            }

            public void text(String t) {
                if (inText[0]) sb.append(t);
            }
        });
        return sb.toString();
    }

    private static List<String> sharedStrings(byte[] xml) {
        List<String> out = new ArrayList<>();
        if (xml == null) return out;
        StringBuilder cur = new StringBuilder();
        boolean[] in = {false, false}; // inSi, inT
        walk(xml, new TagHandler() {
            public void tag(String name, String attrs, boolean self) {
                if (name.equals("si")) { in[0] = true; cur.setLength(0); if (self) { out.add(""); in[0] = false; } }
                else if (name.equals("/si")) { out.add(cur.toString()); in[0] = false; }
                else if (name.equals("t")) in[1] = !self;
                else if (name.equals("/t")) in[1] = false;
                else if (name.equals("rPh")) in[1] = false; // skip phonetic runs
            }

            public void text(String t) {
                if (in[0] && in[1]) cur.append(t);
            }
        });
        return out;
    }

    private static List<String> sheetNames(byte[] xml) {
        List<String> out = new ArrayList<>();
        walk(xml, new TagHandler() {
            public void tag(String name, String attrs, boolean self) {
                if (name.equals("sheet")) {
                    String n = attr(attrs, "name");
                    out.add(n == null ? "Sheet" : n);
                }
            }

            public void text(String t) {}
        });
        return out;
    }

    private static String sheet(byte[] xml, List<String> shared) {
        StringBuilder sb = new StringBuilder();
        String[] cellType = {null};
        StringBuilder val = new StringBuilder();
        boolean[] st = {false, false}; // inValue, rowHasCell
        int[] rows = {0};
        walk(xml, new TagHandler() {
            public void tag(String name, String attrs, boolean self) {
                switch (name) {
                    case "row": st[1] = false; break;
                    case "/row":
                        if (st[1]) sb.append('\n');
                        if (++rows[0] > 20000) st[0] = false;
                        break;
                    case "c": cellType[0] = attr(attrs, "t"); val.setLength(0); break;
                    case "v": case "t": st[0] = !self; break;
                    case "/v": case "/t": st[0] = false; break;
                    case "/c": {
                        String v = val.toString();
                        if ("s".equals(cellType[0])) {
                            try {
                                int k = Integer.parseInt(v.trim());
                                v = k >= 0 && k < shared.size() ? shared.get(k) : "";
                            } catch (NumberFormatException e) {
                                v = "";
                            }
                        } else if ("b".equals(cellType[0])) {
                            v = "1".equals(v.trim()) ? "TRUE" : "FALSE";
                        }
                        if (st[1]) sb.append(" | ");
                        sb.append(v.replace('\n', ' '));
                        st[1] = true;
                        break;
                    }
                    default: break;
                }
            }

            public void text(String t) {
                if (st[0]) val.append(t);
            }
        });
        return sb.toString();
    }

    private static String odf(byte[] xml) {
        StringBuilder sb = new StringBuilder();
        int[] depth = {0}; // inside text:p / text:h
        walk(xml, new TagHandler() {
            public void tag(String name, String attrs, boolean self) {
                switch (name) {
                    case "text:p": case "text:h": if (!self) depth[0]++; else sb.append('\n'); break;
                    case "/text:p": case "/text:h": depth[0] = Math.max(0, depth[0] - 1); sb.append('\n'); break;
                    case "text:tab": sb.append('\t'); break;
                    case "text:line-break": sb.append('\n'); break;
                    case "text:s": {
                        String c = attr(attrs, "text:c");
                        int n = 1;
                        try { if (c != null) n = Integer.parseInt(c); } catch (NumberFormatException ignored) {}
                        for (int i = 0; i < Math.min(n, 50); i++) sb.append(' ');
                        break;
                    }
                    case "/table:table-cell": sb.append('\t'); break;
                    case "/table:table-row": sb.append('\n'); break;
                    case "draw:page": sb.append("\n[Slide]\n"); break;
                    default: break;
                }
            }

            public void text(String t) {
                if (depth[0] > 0) sb.append(t);
            }
        });
        return sb.toString();
    }

    /** Reads at most max bytes from a stream. */
    public static byte[] readAll(InputStream in, long max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) {
            b.write(buf, 0, r);
            if (b.size() > max) throw new IOException("File is larger than " + (max / (1024 * 1024)) + " MB");
        }
        return b.toByteArray();
    }
}
