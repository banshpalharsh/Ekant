package com.banshpallabs.ekant.core.files;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Dependency-free PDF text extractor.
 *
 * Handles: classic and compressed (object stream) files, incremental updates, Flate / LZW /
 * ASCIIHex / ASCII85 / RunLength filters with PNG predictors, Type0 (CID) fonts via ToUnicode
 * CMaps, simple fonts via WinAnsi + /Differences, Form XObjects, inline images, and the standard
 * security handler (RC4 40/128, AES-128, AES-256 R5/R6) with an empty or given user password.
 *
 * It does not do OCR: scanned PDFs have no text layer. Those are sent as page images to vision
 * models instead.
 */
public final class PdfText {

    public static final class Result {
        public String text = "";
        public int pages;
        public boolean encrypted;
        /** Characters of text found per page on average; near 0 means scanned images. */
        public int charsPerPage() {
            return pages == 0 ? 0 : text.length() / pages;
        }
    }

    public static final class PasswordRequiredException extends IOException {
        public PasswordRequiredException() {
            super("This PDF is password protected");
        }
    }

    public static Result extract(byte[] data) throws IOException {
        return extract(data, "");
    }

    public static Result extract(byte[] data, String password) throws IOException {
        if (data.length < 8 || !new String(data, 0, Math.min(data.length, 1024), StandardCharsets.ISO_8859_1).contains("%PDF")) {
            throw new IOException("Not a PDF file");
        }
        PdfText p = new PdfText(data);
        p.scanObjects();
        p.setupEncryption(password == null ? "" : password);
        p.expandObjectStreams();
        Result r = new Result();
        r.encrypted = p.crypt != null;
        List<Map<String, Object>> pages = p.pages();
        StringBuilder out = new StringBuilder();
        int n = 0;
        for (Map<String, Object> page : pages) {
            n++;
            String t = p.pageText(page);
            if (pages.size() > 1) out.append(n == 1 ? "" : "\n\n").append("[Page ").append(n).append("]\n");
            out.append(t);
        }
        r.pages = pages.size();
        r.text = clean(out.toString());
        return r;
    }

    // =========================================================================================
    // COS objects
    // =========================================================================================

    static final class Ref {
        final int num, gen;
        Ref(int num, int gen) { this.num = num; this.gen = gen; }
    }

    static final class Name {
        final String v;
        Name(String v) { this.v = v; }
        @Override public boolean equals(Object o) { return o instanceof Name && ((Name) o).v.equals(v); }
        @Override public int hashCode() { return v.hashCode(); }
        @Override public String toString() { return "/" + v; }
    }

    static final class Str {
        byte[] b;
        Str(byte[] b) { this.b = b; }
    }

    static final class Op {
        final String v;
        Op(String v) { this.v = v; }
    }

    static final class Stream {
        final Map<String, Object> dict;
        final byte[] raw;
        int num, gen;
        Stream(Map<String, Object> dict, byte[] raw) { this.dict = dict; this.raw = raw; }
    }

    private static final Object NULL = new Object();

    // =========================================================================================
    // Lexer / parser
    // =========================================================================================

    static final class Lexer {
        final byte[] d;
        int pos;
        final int end;

        Lexer(byte[] d, int pos, int end) { this.d = d; this.pos = pos; this.end = end; }

        static boolean ws(int c) { return c == 0 || c == 9 || c == 10 || c == 12 || c == 13 || c == 32; }

        static boolean delim(int c) {
            return c == '(' || c == ')' || c == '<' || c == '>' || c == '[' || c == ']' || c == '{' || c == '}' || c == '/' || c == '%';
        }

        void skipWs() {
            while (pos < end) {
                int c = d[pos] & 0xff;
                if (ws(c)) pos++;
                else if (c == '%') { while (pos < end && d[pos] != '\n' && d[pos] != '\r') pos++; }
                else break;
            }
        }

        boolean eof() { skipWs(); return pos >= end; }

        /** Next object; keywords come back as Op. Returns null at EOF or on a stray closing token. */
        Object next() {
            skipWs();
            if (pos >= end) return null;
            int c = d[pos] & 0xff;
            if (c == '<') {
                if (pos + 1 < end && d[pos + 1] == '<') { pos += 2; return dict(); }
                return hexString();
            }
            if (c == '[') { pos++; return array(); }
            if (c == '(') return literalString();
            if (c == '/') return name();
            if (c == ']' || c == '>' || c == ')' || c == '}' || c == '{') {
                pos++;
                if (c == '>' && pos < end && d[pos] == '>') pos++;
                return new Op(String.valueOf((char) c));
            }
            if (c == '+' || c == '-' || c == '.' || (c >= '0' && c <= '9')) return numberOrRef();
            int s = pos;
            while (pos < end && !ws(d[pos] & 0xff) && !delim(d[pos] & 0xff)) pos++;
            if (pos == s) { pos++; return new Op(String.valueOf((char) c)); }
            String k = new String(d, s, pos - s, StandardCharsets.ISO_8859_1);
            switch (k) {
                case "true": return Boolean.TRUE;
                case "false": return Boolean.FALSE;
                case "null": return NULL;
                default: return new Op(k);
            }
        }

        Map<String, Object> dict() {
            Map<String, Object> m = new LinkedHashMap<>();
            while (true) {
                skipWs();
                if (pos >= end) return m;
                if (d[pos] == '>' && pos + 1 < end && d[pos + 1] == '>') { pos += 2; return m; }
                Object k = next();
                if (k == null) return m;
                if (!(k instanceof Name)) {
                    if (k instanceof Op && (">".equals(((Op) k).v))) return m;
                    continue;
                }
                Object v = next();
                if (v instanceof Op && ">".equals(((Op) v).v)) { return m; }
                m.put(((Name) k).v, v);
            }
        }

        List<Object> array() {
            List<Object> a = new ArrayList<>();
            while (true) {
                skipWs();
                if (pos >= end) return a;
                if (d[pos] == ']') { pos++; return a; }
                Object o = next();
                if (o == null) return a;
                a.add(o);
            }
        }

        Name name() {
            pos++;
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            while (pos < end) {
                int c = d[pos] & 0xff;
                if (ws(c) || delim(c)) break;
                if (c == '#' && pos + 2 < end) {
                    int h = hexVal(d[pos + 1]), l = hexVal(d[pos + 2]);
                    if (h >= 0 && l >= 0) { b.write(h * 16 + l); pos += 3; continue; }
                }
                b.write(c);
                pos++;
            }
            return new Name(new String(b.toByteArray(), StandardCharsets.ISO_8859_1));
        }

        Str hexString() {
            pos++;
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int hi = -1;
            while (pos < end && d[pos] != '>') {
                int v = hexVal(d[pos++]);
                if (v < 0) continue;
                if (hi < 0) hi = v; else { b.write(hi * 16 + v); hi = -1; }
            }
            if (hi >= 0) b.write(hi * 16);
            pos++;
            return new Str(b.toByteArray());
        }

        Str literalString() {
            pos++;
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            int depth = 1;
            while (pos < end) {
                int c = d[pos++] & 0xff;
                if (c == '\\' && pos < end) {
                    int e = d[pos++] & 0xff;
                    switch (e) {
                        case 'n': b.write('\n'); break;
                        case 'r': b.write('\r'); break;
                        case 't': b.write('\t'); break;
                        case 'b': b.write('\b'); break;
                        case 'f': b.write('\f'); break;
                        case '\r': if (pos < end && d[pos] == '\n') pos++; break;
                        case '\n': break;
                        default:
                            if (e >= '0' && e <= '7') {
                                int v = e - '0';
                                for (int i = 0; i < 2 && pos < end && d[pos] >= '0' && d[pos] <= '7'; i++) v = v * 8 + (d[pos++] - '0');
                                b.write(v & 0xff);
                            } else b.write(e);
                    }
                } else if (c == '(') { depth++; b.write(c); }
                else if (c == ')') { if (--depth == 0) break; b.write(c); }
                else b.write(c);
            }
            return new Str(b.toByteArray());
        }

        Object numberOrRef() {
            int s = pos;
            pos++;
            while (pos < end) {
                int c = d[pos] & 0xff;
                if ((c >= '0' && c <= '9') || c == '.' || c == '-') pos++; else break;
            }
            String t = new String(d, s, pos - s, StandardCharsets.ISO_8859_1);
            double v;
            try { v = Double.parseDouble(t); } catch (NumberFormatException e) { v = 0; }
            if (t.indexOf('.') < 0 && v >= 0) {
                // look ahead for "gen R"
                int save = pos;
                skipWs();
                int g = pos;
                while (pos < end && d[pos] >= '0' && d[pos] <= '9') pos++;
                if (pos > g && pos - g < 6) {
                    int gen = Integer.parseInt(new String(d, g, pos - g, StandardCharsets.ISO_8859_1));
                    skipWs();
                    if (pos < end && d[pos] == 'R' && (pos + 1 >= end || ws(d[pos + 1] & 0xff) || delim(d[pos + 1] & 0xff))) {
                        pos++;
                        return new Ref((int) v, gen);
                    }
                }
                pos = save;
            }
            return v;
        }
    }

    static int hexVal(byte b) {
        int c = b & 0xff;
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }

    // =========================================================================================
    // File structure
    // =========================================================================================

    private final byte[] data;
    private final Map<Integer, Object> objects = new HashMap<>();
    private final Map<Integer, Integer> objectGen = new HashMap<>();
    private final List<Map<String, Object>> trailers = new ArrayList<>();
    private Crypt crypt;

    private PdfText(byte[] data) {
        this.data = data;
    }

    private static final Pattern OBJ = Pattern.compile("(\\d{1,10})\\s+(\\d{1,5})\\s+obj\\b");

    private void scanObjects() {
        String s = new String(data, StandardCharsets.ISO_8859_1);
        Matcher m = OBJ.matcher(s);
        int minPos = 0;
        while (m.find()) {
            if (m.start() < minPos) continue;
            if (m.start() > 0 && Character.isDigit(s.charAt(m.start() - 1))) continue;
            int num, gen;
            try {
                num = Integer.parseInt(m.group(1));
                gen = Integer.parseInt(m.group(2));
            } catch (NumberFormatException e) {
                continue;
            }
            Lexer lx = new Lexer(data, m.end(), data.length);
            Object o;
            try {
                o = lx.next();
            } catch (RuntimeException e) {
                continue;
            }
            int after = lx.pos;
            lx.skipWs();
            if (o instanceof Map && startsWith(lx.pos, "stream")) {
                @SuppressWarnings("unchecked") Map<String, Object> dict = (Map<String, Object>) o;
                int p = lx.pos + 6;
                if (p < data.length && data[p] == '\r') p++;
                if (p < data.length && data[p] == '\n') p++;
                int len = -1;
                Object l = dict.get("Length");
                if (l instanceof Double) len = (int) (double) (Double) l;
                int endData;
                if (len >= 0 && p + len <= data.length && endstreamNear(p + len)) {
                    endData = p + len;
                } else {
                    int e = indexOf("endstream", p);
                    if (e < 0) e = data.length;
                    endData = e;
                    if (endData > p && data[endData - 1] == '\n') endData--;
                    if (endData > p && data[endData - 1] == '\r') endData--;
                }
                Stream st = new Stream(dict, Arrays.copyOfRange(data, p, Math.max(p, endData)));
                st.num = num;
                st.gen = gen;
                objects.put(num, st);
                objectGen.put(num, gen);
                minPos = endData;
                Object type = dict.get("Type");
                if (type instanceof Name && "XRef".equals(((Name) type).v)) trailers.add(dict);
            } else {
                objects.put(num, o);
                objectGen.put(num, gen);
                minPos = after;
            }
        }
        // classic trailers
        int idx = 0;
        while ((idx = s.indexOf("trailer", idx)) >= 0) {
            Lexer lx = new Lexer(data, idx + 7, data.length);
            Object o = lx.next();
            if (o instanceof Map) {
                @SuppressWarnings("unchecked") Map<String, Object> t = (Map<String, Object>) o;
                trailers.add(t);
            }
            idx += 7;
        }
    }

    private boolean endstreamNear(int p) {
        int q = p;
        while (q < data.length && q < p + 4 && Lexer.ws(data[q] & 0xff)) q++;
        return startsWith(q, "endstream");
    }

    private boolean startsWith(int p, String k) {
        if (p < 0 || p + k.length() > data.length) return false;
        for (int i = 0; i < k.length(); i++) if (data[p + i] != k.charAt(i)) return false;
        return true;
    }

    private int indexOf(String k, int from) {
        byte first = (byte) k.charAt(0);
        outer:
        for (int i = from; i <= data.length - k.length(); i++) {
            if (data[i] != first) continue;
            for (int j = 1; j < k.length(); j++) if (data[i + j] != k.charAt(j)) continue outer;
            return i;
        }
        return -1;
    }

    private void expandObjectStreams() {
        List<Stream> streams = new ArrayList<>();
        for (Object o : objects.values()) {
            if (o instanceof Stream && isType(((Stream) o).dict, "ObjStm")) streams.add((Stream) o);
        }
        for (Stream st : streams) {
            byte[] dec = decode(st);
            if (dec == null) continue;
            int n = intOf(st.dict.get("N"), 0);
            int first = intOf(st.dict.get("First"), 0);
            Lexer hdr = new Lexer(dec, 0, Math.min(first, dec.length));
            int[] nums = new int[n], offs = new int[n];
            int got = 0;
            for (int i = 0; i < n; i++) {
                Object a = hdr.next(), b = hdr.next();
                if (!(a instanceof Double) || !(b instanceof Double)) break;
                nums[i] = (int) (double) (Double) a;
                offs[i] = (int) (double) (Double) b;
                got++;
            }
            for (int i = 0; i < got; i++) {
                if (objects.containsKey(nums[i])) continue;
                int start = first + offs[i];
                if (start >= dec.length) continue;
                Object o = new Lexer(dec, start, dec.length).next();
                if (o != null) objects.put(nums[i], o);
            }
        }
    }

    private Object resolve(Object o) {
        int guard = 0;
        while (o instanceof Ref && guard++ < 32) o = objects.get(((Ref) o).num);
        return o == NULL ? null : o;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> dictOf(Object o) {
        o = resolve(o);
        if (o instanceof Map) return (Map<String, Object>) o;
        if (o instanceof Stream) return ((Stream) o).dict;
        return null;
    }

    private static boolean isType(Map<String, Object> d, String t) {
        Object v = d.get("Type");
        return v instanceof Name && ((Name) v).v.equals(t);
    }

    private int intOf(Object o, int def) {
        o = resolve(o);
        return o instanceof Double ? (int) (double) (Double) o : def;
    }

    // =========================================================================================
    // Pages
    // =========================================================================================

    private List<Map<String, Object>> pages() {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> root = null;
        for (int i = trailers.size() - 1; i >= 0 && root == null; i--) root = dictOf(trailers.get(i).get("Root"));
        if (root == null) {
            for (Object o : objects.values()) {
                if (o instanceof Map && isType(dictOf(o), "Catalog")) { root = dictOf(o); break; }
            }
        }
        if (root != null) {
            walk(dictOf(root.get("Pages")), null, out, java.util.Collections.newSetFromMap(new IdentityHashMap<>()), 0);
        }
        if (out.isEmpty()) {
            List<Integer> nums = new ArrayList<>(objects.keySet());
            java.util.Collections.sort(nums);
            for (int n : nums) {
                Map<String, Object> d = dictOf(objects.get(n));
                if (d != null && isType(d, "Page")) out.add(d);
            }
        }
        return out;
    }

    private void walk(Map<String, Object> node, Object inheritedRes, List<Map<String, Object>> out, Set<Object> seen, int depth) {
        if (node == null || depth > 64 || !seen.add(node) || out.size() > 5000) return;
        Object res = node.containsKey("Resources") ? node.get("Resources") : inheritedRes;
        Object kids = resolve(node.get("Kids"));
        if (kids instanceof List) {
            for (Object k : (List<?>) kids) walk(dictOf(k), res, out, seen, depth + 1);
        } else {
            Map<String, Object> page = new HashMap<>(node);
            if (res != null) page.put("Resources", res);
            out.add(page);
        }
    }

    private String pageText(Map<String, Object> page) {
        Object contents = resolve(page.get("Contents"));
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        if (contents instanceof Stream) {
            byte[] b = decode((Stream) contents);
            if (b != null) all.write(b, 0, b.length);
        } else if (contents instanceof List) {
            for (Object c : (List<?>) contents) {
                Object s = resolve(c);
                if (s instanceof Stream) {
                    byte[] b = decode((Stream) s);
                    if (b != null) { all.write(b, 0, b.length); all.write('\n'); }
                }
            }
        }
        TextState ts = new TextState();
        runContent(all.toByteArray(), dictOf(page.get("Resources")), ts, 0, new HashSet<>());
        return ts.out.toString();
    }

    // =========================================================================================
    // Content stream interpretation
    // =========================================================================================

    static final class TextState {
        final StringBuilder out = new StringBuilder();
        Font font;
        boolean pendingSpace;
        double lastY = Double.NaN;

        void newline() {
            int n = out.length();
            if (n > 0 && out.charAt(n - 1) != '\n') out.append('\n');
            pendingSpace = false;
        }

        void show(String s) {
            if (s.isEmpty()) return;
            int n = out.length();
            if (pendingSpace && n > 0 && !Character.isWhitespace(out.charAt(n - 1)) && !Character.isWhitespace(s.charAt(0))) out.append(' ');
            pendingSpace = false;
            out.append(s);
        }
    }

    private final Map<Object, Font> fontCache = new IdentityHashMap<>();

    private void runContent(byte[] content, Map<String, Object> res, TextState ts, int depth, Set<Object> formsSeen) {
        Lexer lx = new Lexer(content, 0, content.length);
        List<Object> ops = new ArrayList<>();
        Map<String, Object> fonts = res == null ? null : dictOf(res.get("Font"));
        while (true) {
            Object t;
            try {
                t = lx.next();
            } catch (RuntimeException e) {
                break;
            }
            if (t == null) break;
            if (!(t instanceof Op)) {
                ops.add(t);
                if (ops.size() > 64) ops.remove(0);
                continue;
            }
            String op = ((Op) t).v;
            switch (op) {
                case "BT":
                    ts.lastY = Double.NaN;
                    break;
                case "Tf":
                    if (ops.size() >= 2 && ops.get(ops.size() - 2) instanceof Name && fonts != null) {
                        Object f = fonts.get(((Name) ops.get(ops.size() - 2)).v);
                        ts.font = font(f);
                    }
                    break;
                case "Tj":
                    if (!ops.isEmpty() && ops.get(ops.size() - 1) instanceof Str) ts.show(decodeText(ts.font, ((Str) ops.get(ops.size() - 1)).b));
                    break;
                case "'":
                case "\"":
                    ts.newline();
                    if (!ops.isEmpty() && ops.get(ops.size() - 1) instanceof Str) ts.show(decodeText(ts.font, ((Str) ops.get(ops.size() - 1)).b));
                    break;
                case "TJ":
                    if (!ops.isEmpty() && ops.get(ops.size() - 1) instanceof List) {
                        for (Object e : (List<?>) ops.get(ops.size() - 1)) {
                            if (e instanceof Str) ts.show(decodeText(ts.font, ((Str) e).b));
                            else if (e instanceof Double && (Double) e < -180) ts.pendingSpace = true;
                        }
                    }
                    break;
                case "Td":
                case "TD":
                    if (ops.size() >= 2 && ops.get(ops.size() - 1) instanceof Double && ops.get(ops.size() - 2) instanceof Double) {
                        double tx = (Double) ops.get(ops.size() - 2), ty = (Double) ops.get(ops.size() - 1);
                        if (Math.abs(ty) > 0.5) ts.newline();
                        else if (tx > 0.5) ts.pendingSpace = true;
                    }
                    break;
                case "Tm":
                    if (ops.size() >= 6 && ops.get(ops.size() - 1) instanceof Double) {
                        double y = (Double) ops.get(ops.size() - 1);
                        if (!Double.isNaN(ts.lastY) && Math.abs(y - ts.lastY) > 1.0) ts.newline();
                        else if (!Double.isNaN(ts.lastY)) ts.pendingSpace = true;
                        ts.lastY = y;
                    }
                    break;
                case "T*":
                    ts.newline();
                    break;
                case "Do":
                    if (depth < 4 && !ops.isEmpty() && ops.get(ops.size() - 1) instanceof Name && res != null) {
                        Map<String, Object> xo = dictOf(res.get("XObject"));
                        Object x = xo == null ? null : resolve(xo.get(((Name) ops.get(ops.size() - 1)).v));
                        if (x instanceof Stream) {
                            Stream form = (Stream) x;
                            Object sub = form.dict.get("Subtype");
                            if (sub instanceof Name && "Form".equals(((Name) sub).v) && formsSeen.add(form)) {
                                byte[] b = decode(form);
                                Map<String, Object> fr = dictOf(form.dict.get("Resources"));
                                if (b != null) runContent(b, fr != null ? fr : res, ts, depth + 1, formsSeen);
                                formsSeen.remove(form);
                            }
                        }
                    }
                    break;
                case "BI":
                    skipInlineImage(lx);
                    break;
                default:
                    break;
            }
            ops.clear();
        }
    }

    private static void skipInlineImage(Lexer lx) {
        // skip dictionary up to "ID", then binary data up to whitespace + "EI" + whitespace
        while (true) {
            Object o = lx.next();
            if (o == null) return;
            if (o instanceof Op && "ID".equals(((Op) o).v)) break;
        }
        lx.pos++;
        byte[] d = lx.d;
        for (int i = lx.pos; i < lx.end - 2; i++) {
            if (Lexer.ws(d[i] & 0xff) && d[i + 1] == 'E' && d[i + 2] == 'I' && (i + 3 >= lx.end || Lexer.ws(d[i + 3] & 0xff))) {
                lx.pos = i + 3;
                return;
            }
        }
        lx.pos = lx.end;
    }

    // =========================================================================================
    // Fonts
    // =========================================================================================

    static final class Font {
        boolean type0;
        CMap toUnicode;
        String[] simple; // 256 entries for simple fonts
    }

    private Font font(Object ref) {
        Object o = resolve(ref);
        if (o == null) return null;
        Font f = fontCache.get(o);
        if (f != null) return f;
        Map<String, Object> d = dictOf(o);
        f = new Font();
        if (d != null) {
            Object sub = d.get("Subtype");
            f.type0 = sub instanceof Name && "Type0".equals(((Name) sub).v);
            Object tu = resolve(d.get("ToUnicode"));
            if (tu instanceof Stream) {
                byte[] b = decode((Stream) tu);
                if (b != null) f.toUnicode = CMap.parse(b);
            }
            if (!f.type0) f.simple = simpleEncoding(d.get("Encoding"));
        }
        fontCache.put(o, f);
        return f;
    }

    private String[] simpleEncoding(Object enc) {
        String[] table = new String[256];
        Charset cp1252 = Charset.forName("windows-1252");
        for (int i = 0; i < 256; i++) {
            String s = new String(new byte[]{(byte) i}, cp1252);
            table[i] = (i < 32 && i != 9 && i != 10 && i != 13) ? "" : s;
        }
        Object e = resolve(enc);
        Map<String, Object> ed = e instanceof Map ? dictOf(e) : null;
        if (ed != null) {
            Object diff = resolve(ed.get("Differences"));
            if (diff instanceof List) {
                int code = 0;
                for (Object x : (List<?>) diff) {
                    if (x instanceof Double) code = (int) (double) (Double) x;
                    else if (x instanceof Name) {
                        if (code >= 0 && code < 256) {
                            String g = Glyphs.toUnicode(((Name) x).v);
                            if (g != null) table[code] = g;
                        }
                        code++;
                    }
                }
            }
        }
        return table;
    }

    private static String decodeText(Font f, byte[] b) {
        if (f == null) return new String(b, StandardCharsets.ISO_8859_1).replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "");
        StringBuilder sb = new StringBuilder();
        if (f.toUnicode != null) {
            int i = 0;
            while (i < b.length) {
                int len = f.toUnicode.codeLength(b, i, f.type0 ? 2 : 1);
                int code = 0;
                for (int k = 0; k < len && i + k < b.length; k++) code = (code << 8) | (b[i + k] & 0xff);
                String u = f.toUnicode.lookup(len, code);
                if (u != null) sb.append(u);
                else if (!f.type0 && f.simple != null && len == 1) sb.append(f.simple[code & 0xff]);
                i += len;
            }
            return sb.toString();
        }
        if (f.type0) return ""; // CIDs without a Unicode map cannot be decoded reliably
        for (byte x : b) sb.append(f.simple[x & 0xff]);
        return sb.toString();
    }

    /** ToUnicode CMap: codespace ranges + bfchar/bfrange. */
    static final class CMap {
        final List<int[]> codespaces = new ArrayList<>(); // {len, lo, hi}
        final Map<Long, String> map = new HashMap<>();

        static CMap parse(byte[] b) {
            CMap c = new CMap();
            Lexer lx = new Lexer(b, 0, b.length);
            List<Object> ops = new ArrayList<>();
            String mode = null;
            while (true) {
                Object t = lx.next();
                if (t == null) break;
                if (t instanceof Op) {
                    String op = ((Op) t).v;
                    if (op.equals("begincodespacerange") || op.equals("beginbfchar") || op.equals("beginbfrange")) {
                        mode = op;
                        ops.clear();
                    } else if (op.equals("endcodespacerange")) {
                        for (int i = 0; i + 1 < ops.size(); i += 2) {
                            if (ops.get(i) instanceof Str && ops.get(i + 1) instanceof Str) {
                                byte[] lo = ((Str) ops.get(i)).b, hi = ((Str) ops.get(i + 1)).b;
                                c.codespaces.add(new int[]{lo.length, toInt(lo), toInt(hi)});
                            }
                        }
                        mode = null;
                        ops.clear();
                    } else if (op.equals("endbfchar")) {
                        for (int i = 0; i + 1 < ops.size(); i += 2) {
                            if (ops.get(i) instanceof Str) {
                                byte[] src = ((Str) ops.get(i)).b;
                                String dst = dst(ops.get(i + 1));
                                if (dst != null) c.map.put(key(src.length, toInt(src)), dst);
                            }
                        }
                        mode = null;
                        ops.clear();
                    } else if (op.equals("endbfrange")) {
                        for (int i = 0; i + 2 < ops.size(); i += 3) {
                            if (!(ops.get(i) instanceof Str) || !(ops.get(i + 1) instanceof Str)) continue;
                            byte[] lo = ((Str) ops.get(i)).b;
                            int a = toInt(lo), z = toInt(((Str) ops.get(i + 1)).b);
                            if (z < a || z - a > 65535) continue;
                            Object d = ops.get(i + 2);
                            if (d instanceof Str) {
                                byte[] base = ((Str) d).b;
                                for (int code = a; code <= z; code++) {
                                    byte[] cur = base.clone();
                                    int add = code - a;
                                    // increment the last UTF-16 unit
                                    if (cur.length >= 2) {
                                        int last = ((cur[cur.length - 2] & 0xff) << 8 | (cur[cur.length - 1] & 0xff)) + add;
                                        cur[cur.length - 2] = (byte) (last >> 8);
                                        cur[cur.length - 1] = (byte) last;
                                    } else if (cur.length == 1) {
                                        cur[0] = (byte) ((cur[0] & 0xff) + add);
                                    }
                                    c.map.put(key(lo.length, code), utf16(cur));
                                }
                            } else if (d instanceof List) {
                                List<?> arr = (List<?>) d;
                                for (int code = a; code <= z && code - a < arr.size(); code++) {
                                    String s = dst(arr.get(code - a));
                                    if (s != null) c.map.put(key(lo.length, code), s);
                                }
                            }
                        }
                        mode = null;
                        ops.clear();
                    } else {
                        if (mode == null) ops.clear();
                    }
                } else if (mode != null) {
                    ops.add(t);
                }
            }
            return c;
        }

        static String dst(Object o) {
            if (o instanceof Str) return utf16(((Str) o).b);
            if (o instanceof Name) return Glyphs.toUnicode(((Name) o).v);
            return null;
        }

        static String utf16(byte[] b) {
            if (b.length == 1) return String.valueOf((char) (b[0] & 0xff));
            String s = new String(b, StandardCharsets.UTF_16BE);
            return s.replace("\u0000", "");
        }

        static int toInt(byte[] b) {
            int v = 0;
            for (byte x : b) v = (v << 8) | (x & 0xff);
            return v;
        }

        static long key(int len, int code) {
            return ((long) len << 32) | (code & 0xffffffffL);
        }

        int codeLength(byte[] b, int i, int def) {
            if (codespaces.isEmpty()) return def;
            for (int len = 1; len <= 4 && i + len <= b.length; len++) {
                int code = 0;
                for (int k = 0; k < len; k++) code = (code << 8) | (b[i + k] & 0xff);
                for (int[] cs : codespaces) {
                    if (cs[0] == len && code >= cs[1] && code <= cs[2]) return len;
                }
            }
            return def;
        }

        String lookup(int len, int code) {
            return map.get(key(len, code));
        }
    }

    // =========================================================================================
    // Filters
    // =========================================================================================

    private byte[] decode(Stream s) {
        byte[] b = s.raw;
        if (crypt != null && !isType(s.dict, "XRef")) b = crypt.decrypt(b, s.num, s.gen);
        Object f = resolve(s.dict.get("Filter"));
        Object p = resolve(s.dict.get("DecodeParms"));
        List<Object> filters = new ArrayList<>(), parms = new ArrayList<>();
        if (f instanceof Name) { filters.add(f); parms.add(p); }
        else if (f instanceof List) {
            filters.addAll((List<?>) f);
            for (int i = 0; i < filters.size(); i++) parms.add(p instanceof List && i < ((List<?>) p).size() ? ((List<?>) p).get(i) : null);
        }
        try {
            for (int i = 0; i < filters.size(); i++) {
                Object fi = resolve(filters.get(i));
                if (!(fi instanceof Name)) return null;
                Map<String, Object> dp = dictOf(parms.get(i));
                switch (((Name) fi).v) {
                    case "FlateDecode": case "Fl": b = predict(inflate(b), dp); break;
                    case "LZWDecode": case "LZW": b = predict(lzw(b, dp == null ? 1 : intOf(dp.get("EarlyChange"), 1)), dp); break;
                    case "ASCIIHexDecode": case "AHx": b = asciiHex(b); break;
                    case "ASCII85Decode": case "A85": b = ascii85(b); break;
                    case "RunLengthDecode": case "RL": b = runLength(b); break;
                    case "Crypt": break;
                    default: return null; // image codecs
                }
            }
        } catch (Exception e) {
            return null;
        }
        return b;
    }

    static byte[] inflate(byte[] in) {
        byte[] out = inflate(in, false);
        if (out == null || out.length == 0) {
            byte[] raw = inflate(in, true);
            if (raw != null && raw.length > 0) out = raw;
        }
        return out == null ? new byte[0] : out;
    }

    private static byte[] inflate(byte[] in, boolean nowrap) {
        Inflater inf = new Inflater(nowrap);
        inf.setInput(in);
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(64, in.length * 3));
        byte[] buf = new byte[65536];
        try {
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) break;
                }
                bos.write(buf, 0, n);
                if (bos.size() > 200 * 1024 * 1024) break;
            }
        } catch (DataFormatException e) {
            // keep what was decoded (truncated streams are common)
        } finally {
            inf.end();
        }
        return bos.toByteArray();
    }

    private byte[] predict(byte[] b, Map<String, Object> dp) {
        if (dp == null) return b;
        int pred = intOf(dp.get("Predictor"), 1);
        if (pred < 10) return b;
        int colors = intOf(dp.get("Colors"), 1), bpc = intOf(dp.get("BitsPerComponent"), 8), cols = intOf(dp.get("Columns"), 1);
        int bpp = Math.max(1, colors * bpc / 8);
        int row = (cols * colors * bpc + 7) / 8;
        ByteArrayOutputStream out = new ByteArrayOutputStream(b.length);
        byte[] prev = new byte[row];
        int i = 0;
        while (i + 1 + row <= b.length) {
            int type = b[i] & 0xff;
            byte[] cur = Arrays.copyOfRange(b, i + 1, i + 1 + row);
            for (int x = 0; x < row; x++) {
                int left = x >= bpp ? cur[x - bpp] & 0xff : 0;
                int up = prev[x] & 0xff;
                int ul = x >= bpp ? prev[x - bpp] & 0xff : 0;
                int v = cur[x] & 0xff;
                switch (type) {
                    case 1: v += left; break;
                    case 2: v += up; break;
                    case 3: v += (left + up) / 2; break;
                    case 4: {
                        int p = left + up - ul, pa = Math.abs(p - left), pb = Math.abs(p - up), pc = Math.abs(p - ul);
                        v += (pa <= pb && pa <= pc) ? left : (pb <= pc ? up : ul);
                        break;
                    }
                    default: break;
                }
                cur[x] = (byte) v;
            }
            out.write(cur, 0, row);
            prev = cur;
            i += 1 + row;
        }
        return out.toByteArray();
    }

    static byte[] asciiHex(byte[] b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int hi = -1;
        for (byte x : b) {
            if (x == '>') break;
            int v = hexVal(x);
            if (v < 0) continue;
            if (hi < 0) hi = v; else { o.write(hi * 16 + v); hi = -1; }
        }
        if (hi >= 0) o.write(hi * 16);
        return o.toByteArray();
    }

    static byte[] ascii85(byte[] b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        long acc = 0;
        int n = 0;
        int start = 0;
        if (b.length >= 2 && b[0] == '<' && b[1] == '~') start = 2;
        for (int i = start; i < b.length; i++) {
            int c = b[i] & 0xff;
            if (c == '~') break;
            if (Lexer.ws(c)) continue;
            if (c == 'z' && n == 0) { o.write(0); o.write(0); o.write(0); o.write(0); continue; }
            if (c < '!' || c > 'u') continue;
            acc = acc * 85 + (c - '!');
            if (++n == 5) {
                for (int k = 3; k >= 0; k--) o.write((int) (acc >> (8 * k)) & 0xff);
                acc = 0;
                n = 0;
            }
        }
        if (n > 1) {
            for (int k = n; k < 5; k++) acc = acc * 85 + 84;
            for (int k = 3; k >= 5 - n; k--) o.write((int) (acc >> (8 * k)) & 0xff);
        }
        return o.toByteArray();
    }

    static byte[] runLength(byte[] b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int i = 0;
        while (i < b.length) {
            int len = b[i++] & 0xff;
            if (len == 128) break;
            if (len < 128) {
                int n = Math.min(len + 1, b.length - i);
                o.write(b, i, n);
                i += n;
            } else if (i < b.length) {
                for (int k = 0; k < 257 - len; k++) o.write(b[i]);
                i++;
            }
        }
        return o.toByteArray();
    }

    static byte[] lzw(byte[] in, int earlyChange) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<byte[]> table = new ArrayList<>();
        resetLzw(table);
        int codeLen = 9;
        long buf = 0;
        int bits = 0;
        byte[] prev = null;
        for (byte x : in) {
            buf = (buf << 8) | (x & 0xff);
            bits += 8;
            while (bits >= codeLen) {
                int code = (int) ((buf >> (bits - codeLen)) & ((1 << codeLen) - 1));
                bits -= codeLen;
                if (code == 256) {
                    resetLzw(table);
                    codeLen = 9;
                    prev = null;
                    continue;
                }
                if (code == 257) return out.toByteArray();
                byte[] entry;
                if (code < table.size()) {
                    entry = table.get(code);
                    if (prev != null) table.add(concat(prev, entry[0]));
                } else if (prev != null) {
                    entry = concat(prev, prev[0]);
                    table.add(entry);
                } else {
                    return out.toByteArray();
                }
                out.write(entry, 0, entry.length);
                prev = entry;
                int size = table.size() + earlyChange;
                if (size >= 4096) codeLen = 12;
                else if (size >= 2048) codeLen = 12;
                else if (size >= 1024) codeLen = 11;
                else if (size >= 512) codeLen = 10;
            }
        }
        return out.toByteArray();
    }

    private static void resetLzw(List<byte[]> table) {
        table.clear();
        for (int i = 0; i < 256; i++) table.add(new byte[]{(byte) i});
        table.add(new byte[0]);
        table.add(new byte[0]);
    }

    private static byte[] concat(byte[] a, byte b) {
        byte[] r = Arrays.copyOf(a, a.length + 1);
        r[a.length] = b;
        return r;
    }

    // =========================================================================================
    // Standard security handler
    // =========================================================================================

    private static final byte[] PAD = {
            (byte) 0x28, (byte) 0xBF, (byte) 0x4E, (byte) 0x5E, (byte) 0x4E, (byte) 0x75, (byte) 0x8A, (byte) 0x41,
            (byte) 0x64, (byte) 0x00, (byte) 0x4E, (byte) 0x56, (byte) 0xFF, (byte) 0xFA, (byte) 0x01, (byte) 0x08,
            (byte) 0x2E, (byte) 0x2E, (byte) 0x00, (byte) 0xB6, (byte) 0xD0, (byte) 0x68, (byte) 0x3E, (byte) 0x80,
            (byte) 0x2F, (byte) 0x0C, (byte) 0xA9, (byte) 0xFE, (byte) 0x64, (byte) 0x53, (byte) 0x69, (byte) 0x7A};

    private static final class Crypt {
        byte[] key;
        boolean aes;
        boolean aes256;

        byte[] decrypt(byte[] in, int num, int gen) {
            try {
                if (aes256) return aesCbc(key, in);
                byte[] k = new byte[key.length + 5 + (aes ? 4 : 0)];
                System.arraycopy(key, 0, k, 0, key.length);
                k[key.length] = (byte) num;
                k[key.length + 1] = (byte) (num >> 8);
                k[key.length + 2] = (byte) (num >> 16);
                k[key.length + 3] = (byte) gen;
                k[key.length + 4] = (byte) (gen >> 8);
                if (aes) System.arraycopy(new byte[]{0x73, 0x41, 0x6C, 0x54}, 0, k, key.length + 5, 4);
                byte[] h = MessageDigest.getInstance("MD5").digest(k);
                byte[] ok = Arrays.copyOf(h, Math.min(key.length + 5, 16));
                return aes ? aesCbc(ok, in) : rc4(ok, in);
            } catch (Exception e) {
                return in;
            }
        }
    }

    private void setupEncryption(String password) throws IOException {
        Map<String, Object> trailer = null;
        for (int i = trailers.size() - 1; i >= 0; i--) {
            if (trailers.get(i).containsKey("Encrypt")) { trailer = trailers.get(i); break; }
        }
        if (trailer == null) return;
        Map<String, Object> enc = dictOf(trailer.get("Encrypt"));
        if (enc == null) return;
        Object filter = enc.get("Filter");
        if (!(filter instanceof Name) || !"Standard".equals(((Name) filter).v)) {
            throw new IOException("This PDF uses an unsupported encryption (" + filter + ")");
        }
        int v = intOf(enc.get("V"), 0), r = intOf(enc.get("R"), 2);
        byte[] o = strBytes(enc.get("O")), u = strBytes(enc.get("U"));
        int perms = intOf(enc.get("P"), 0);
        Object idObj = resolve(trailer.get("ID"));
        byte[] id0 = new byte[0];
        if (idObj instanceof List && !((List<?>) idObj).isEmpty()) id0 = strBytes(((List<?>) idObj).get(0));
        byte[] pw = password.getBytes(StandardCharsets.UTF_8);
        Crypt c = new Crypt();
        try {
            if (r >= 5) {
                c.aes256 = true;
                byte[] ue = strBytes(enc.get("UE"));
                byte[] vSalt = Arrays.copyOfRange(u, 32, 40), kSalt = Arrays.copyOfRange(u, 40, 48);
                if (pw.length > 127) pw = Arrays.copyOf(pw, 127);
                byte[] h = r == 5 ? sha256(cat(pw, vSalt)) : hash2B(pw, vSalt, new byte[0]);
                if (!Arrays.equals(Arrays.copyOf(h, 32), Arrays.copyOf(u, 32))) throw new PasswordRequiredException();
                byte[] ik = r == 5 ? sha256(cat(pw, kSalt)) : hash2B(pw, kSalt, new byte[0]);
                Cipher ci = Cipher.getInstance("AES/CBC/NoPadding");
                ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(ik, "AES"), new IvParameterSpec(new byte[16]));
                c.key = ci.doFinal(ue);
            } else {
                int len = r == 2 ? 5 : intOf(enc.get("Length"), 40) / 8;
                if (len < 5 || len > 16) len = r == 2 ? 5 : 16;
                if (v == 4) {
                    Map<String, Object> cf = dictOf(enc.get("CF"));
                    Object stmF = enc.get("StmF");
                    Map<String, Object> filt = cf != null && stmF instanceof Name ? dictOf(cf.get(((Name) stmF).v)) : null;
                    Object cfm = filt == null ? null : filt.get("CFM");
                    c.aes = cfm instanceof Name && "AESV2".equals(((Name) cfm).v);
                    if (cfm instanceof Name && "None".equals(((Name) cfm).v)) return;
                    if (stmF instanceof Name && "Identity".equals(((Name) stmF).v)) return;
                    len = 16;
                }
                byte[] padded = new byte[32];
                int n = Math.min(pw.length, 32);
                System.arraycopy(pw, 0, padded, 0, n);
                System.arraycopy(PAD, 0, padded, n, 32 - n);
                MessageDigest md5 = MessageDigest.getInstance("MD5");
                md5.update(padded);
                md5.update(o);
                md5.update(new byte[]{(byte) perms, (byte) (perms >> 8), (byte) (perms >> 16), (byte) (perms >> 24)});
                md5.update(id0);
                Object em = enc.get("EncryptMetadata");
                if (r >= 4 && Boolean.FALSE.equals(em)) md5.update(new byte[]{-1, -1, -1, -1});
                byte[] key = Arrays.copyOf(md5.digest(), len);
                if (r >= 3) for (int i = 0; i < 50; i++) key = Arrays.copyOf(MessageDigest.getInstance("MD5").digest(key), len);
                // verify user password
                boolean ok;
                if (r == 2) {
                    ok = Arrays.equals(rc4(key, PAD), Arrays.copyOf(u, 32));
                } else {
                    MessageDigest m2 = MessageDigest.getInstance("MD5");
                    m2.update(PAD);
                    m2.update(id0);
                    byte[] x = rc4(key, m2.digest());
                    for (int i = 1; i <= 19; i++) {
                        byte[] k2 = new byte[key.length];
                        for (int j = 0; j < key.length; j++) k2[j] = (byte) (key[j] ^ i);
                        x = rc4(k2, x);
                    }
                    ok = Arrays.equals(Arrays.copyOf(x, 16), Arrays.copyOf(u, 16));
                }
                if (!ok) throw new PasswordRequiredException();
                c.key = key;
            }
        } catch (PasswordRequiredException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Could not decrypt PDF: " + e.getMessage());
        }
        crypt = c;
    }

    private byte[] strBytes(Object o) {
        o = resolve(o);
        return o instanceof Str ? ((Str) o).b : new byte[0];
    }

    private static byte[] cat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] r = new byte[n];
        int off = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, r, off, p.length); off += p.length; }
        return r;
    }

    private static byte[] sha256(byte[] b) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(b);
    }

    /** ISO 32000-2 algorithm 2.B (R6 password hash). */
    private static byte[] hash2B(byte[] pw, byte[] salt, byte[] udata) throws Exception {
        byte[] k = sha256(cat(pw, salt, udata));
        for (int i = 0; ; i++) {
            byte[] one = cat(pw, k, udata);
            byte[] k1 = new byte[one.length * 64];
            for (int j = 0; j < 64; j++) System.arraycopy(one, 0, k1, j * one.length, one.length);
            Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(Arrays.copyOf(k, 16), "AES"), new IvParameterSpec(Arrays.copyOfRange(k, 16, 32)));
            byte[] e = c.doFinal(k1);
            int sum = 0;
            for (int j = 0; j < 16; j++) sum += e[j] & 0xff;
            String alg = sum % 3 == 0 ? "SHA-256" : sum % 3 == 1 ? "SHA-384" : "SHA-512";
            k = MessageDigest.getInstance(alg).digest(e);
            if (i >= 63 && (e[e.length - 1] & 0xff) <= i - 31) break;
        }
        return Arrays.copyOf(k, 32);
    }

    static byte[] rc4(byte[] key, byte[] data) {
        int[] s = new int[256];
        for (int i = 0; i < 256; i++) s[i] = i;
        for (int i = 0, j = 0; i < 256; i++) {
            j = (j + s[i] + (key[i % key.length] & 0xff)) & 0xff;
            int t = s[i]; s[i] = s[j]; s[j] = t;
        }
        byte[] out = new byte[data.length];
        for (int k = 0, i = 0, j = 0; k < data.length; k++) {
            i = (i + 1) & 0xff;
            j = (j + s[i]) & 0xff;
            int t = s[i]; s[i] = s[j]; s[j] = t;
            out[k] = (byte) (data[k] ^ s[(s[i] + s[j]) & 0xff]);
        }
        return out;
    }

    static byte[] aesCbc(byte[] key, byte[] in) throws Exception {
        if (in.length < 32) return new byte[0];
        Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(Arrays.copyOf(in, 16)));
        int len = (in.length - 16) / 16 * 16;
        byte[] out = c.doFinal(in, 16, len);
        int pad = out.length > 0 ? out[out.length - 1] & 0xff : 0;
        if (pad >= 1 && pad <= 16 && pad <= out.length) out = Arrays.copyOf(out, out.length - pad);
        return out;
    }

    // =========================================================================================
    // Output cleanup
    // =========================================================================================

    static String clean(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        int blank = 0;
        for (String line : s.split("\n", -1)) {
            String t = line.replace(' ', ' ').replaceAll("[ \\t]+", " ").trim();
            if (t.isEmpty()) {
                if (++blank > 1) continue;
            } else {
                blank = 0;
            }
            sb.append(t).append('\n');
        }
        return sb.toString().trim();
    }

    /** Adobe glyph names commonly found in /Differences arrays. */
    static final class Glyphs {
        private static final Map<String, String> M = new HashMap<>();

        static {
            String[] pairs = {
                    "space", " ", "exclam", "!", "quotedbl", "\"", "numbersign", "#", "dollar", "$", "percent", "%",
                    "ampersand", "&", "quotesingle", "'", "quoteright", "’", "quoteleft", "‘", "parenleft", "(",
                    "parenright", ")", "asterisk", "*", "plus", "+", "comma", ",", "hyphen", "-", "minus", "−",
                    "period", ".", "slash", "/", "zero", "0", "one", "1", "two", "2", "three", "3", "four", "4",
                    "five", "5", "six", "6", "seven", "7", "eight", "8", "nine", "9", "colon", ":", "semicolon", ";",
                    "less", "<", "equal", "=", "greater", ">", "question", "?", "at", "@", "bracketleft", "[",
                    "backslash", "\\", "bracketright", "]", "asciicircum", "^", "underscore", "_", "grave", "`",
                    "braceleft", "{", "bar", "|", "braceright", "}", "asciitilde", "~", "bullet", "•",
                    "endash", "–", "emdash", "—", "quotedblleft", "“", "quotedblright", "”",
                    "quotesinglbase", "‚", "quotedblbase", "„", "ellipsis", "…", "fi", "fi", "fl", "fl",
                    "ff", "ff", "ffi", "ffi", "ffl", "ffl", "degree", "°", "copyright", "©", "registered", "®",
                    "trademark", "™", "Euro", "€", "sterling", "£", "yen", "¥", "section", "§",
                    "paragraph", "¶", "dagger", "†", "daggerdbl", "‡", "periodcentered", "·",
                    "multiply", "×", "divide", "÷", "plusminus", "±", "nbspace", " ", "uni00A0", " ",
                    "rupee", "₹", "germandbls", "ß", "eacute", "é", "egrave", "è", "aacute", "á",
                    "agrave", "à", "ccedilla", "ç", "udieresis", "ü", "odieresis", "ö", "adieresis", "ä",
                    "ntilde", "ñ"};
            for (int i = 0; i < pairs.length; i += 2) M.put(pairs[i], pairs[i + 1]);
        }

        static String toUnicode(String name) {
            String s = M.get(name);
            if (s != null) return s;
            if (name.length() == 1) return name;
            if (name.startsWith("uni") && name.length() >= 7) {
                try {
                    StringBuilder sb = new StringBuilder();
                    for (int i = 3; i + 4 <= name.length(); i += 4) sb.append((char) Integer.parseInt(name.substring(i, i + 4), 16));
                    return sb.toString();
                } catch (NumberFormatException ignored) {
                }
            }
            if (name.startsWith("u") && name.length() >= 5 && name.length() <= 7) {
                try {
                    return new String(Character.toChars(Integer.parseInt(name.substring(1), 16)));
                } catch (IllegalArgumentException ignored) {
                }
            }
            int dot = name.indexOf('.');
            if (dot > 0) return toUnicode(name.substring(0, dot));
            return null;
        }
    }
}
