package com.banshpallabs.ekant.core;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * Minimal streaming GGUF metadata reader (v2/v3). Reads the key/value section only, never the
 * tensor data, so it is fast even for multi-GB files and works on content:// streams.
 */
public final class GgufReader {
    private static final int T_U8 = 0, T_I8 = 1, T_U16 = 2, T_I16 = 3, T_U32 = 4, T_I32 = 5,
            T_F32 = 6, T_BOOL = 7, T_STRING = 8, T_ARRAY = 9, T_U64 = 10, T_I64 = 11, T_F64 = 12;

    private static final long MAX_STRING = 64L * 1024 * 1024;
    private static final long MAX_KV = 1_000_000;

    private final InputStream in;
    private final byte[] buf = new byte[8];

    private GgufReader(InputStream in) {
        this.in = in;
    }

    /** True if the first four bytes are the GGUF magic. */
    public static boolean isGguf(InputStream in) throws IOException {
        byte[] m = new byte[4];
        int n = 0;
        while (n < 4) {
            int r = in.read(m, n, 4 - n);
            if (r < 0) return false;
            n += r;
        }
        return m[0] == 'G' && m[1] == 'G' && m[2] == 'U' && m[3] == 'F';
    }

    public static GgufInfo read(File file) throws IOException {
        try (InputStream in = new BufferedInputStream(new FileInputStream(file), 1 << 16)) {
            GgufInfo info = read(in);
            info.fileSize = file.length();
            return info;
        }
    }

    public static GgufInfo read(InputStream raw) throws IOException {
        InputStream in = raw instanceof BufferedInputStream ? raw : new BufferedInputStream(raw, 1 << 16);
        if (!isGguf(in)) throw new IOException("Not a GGUF file (bad magic)");
        return new GgufReader(in).parse();
    }

    private GgufInfo parse() throws IOException {
        GgufInfo info = new GgufInfo();
        info.version = u32();
        if (info.version < 2 || info.version > 3) {
            throw new IOException("Unsupported GGUF version " + info.version);
        }
        info.tensorCount = u64();
        long kvCount = u64();
        if (kvCount < 0 || kvCount > MAX_KV) throw new IOException("Corrupt GGUF (kv count)");

        // Architecture-scoped keys are prefixed with the architecture name, which is normally
        // the first key. Keep raw values until the architecture is known.
        java.util.HashMap<String, Object> values = new java.util.HashMap<>();
        for (long i = 0; i < kvCount; i++) {
            String key = string();
            int type = (int) u32();
            Object v = readValue(key, type);
            if (v != null) values.put(key, v);
        }

        Object arch = values.get("general.architecture");
        if (arch instanceof String) info.architecture = (String) arch;
        String a = info.architecture + ".";
        info.name = str(values.get("general.name"));
        info.sizeLabel = str(values.get("general.size_label"));
        info.fileType = (int) num(values.get("general.file_type"), -1);
        info.contextLength = num(values.get(a + "context_length"), 0);
        info.blockCount = (int) num(values.get(a + "block_count"), 0);
        info.embeddingLength = num(values.get(a + "embedding_length"), 0);
        info.headCount = maxOf(values.get(a + "attention.head_count"));
        info.headCountKv = longs(values.get(a + "attention.head_count_kv"));
        info.keyLength = num(values.get(a + "attention.key_length"), 0);
        info.valueLength = num(values.get(a + "attention.value_length"), 0);
        info.slidingWindow = num(values.get(a + "attention.sliding_window"), 0);
        info.chatTemplate = str(values.get("tokenizer.chat_template"));
        if (info.isMmproj()) {
            info.projectorType = str(values.get("clip.projector_type"));
            boolean hasV = values.containsKey("clip.has_vision_encoder");
            boolean hasA = values.containsKey("clip.has_audio_encoder");
            info.clipVision = hasV ? num(values.get("clip.has_vision_encoder"), 0) != 0 : !hasA;
            info.clipAudio = hasA && num(values.get("clip.has_audio_encoder"), 0) != 0;
        }
        return info;
    }

    /** Returns the value for keys we care about; skips everything else (e.g. token tables). */
    private Object readValue(String key, int type) throws IOException {
        boolean wanted = key.startsWith("general.") || key.equals("tokenizer.chat_template")
                || (!key.startsWith("tokenizer.") && key.indexOf('.') > 0);
        if (type == T_ARRAY) {
            int elemType = (int) u32();
            long count = u64();
            if (count < 0) throw new IOException("Corrupt GGUF (array length)");
            boolean smallNumeric = wanted && count <= 4096 && elemType != T_STRING && elemType != T_ARRAY;
            if (smallNumeric) {
                long[] out = new long[(int) count];
                for (int i = 0; i < count; i++) out[i] = (long) scalarAsDouble(elemType);
                return out;
            }
            skipArray(elemType, count);
            return null;
        }
        if (type == T_STRING) {
            if (wanted) return string();
            skipString();
            return null;
        }
        double d = scalarAsDouble(type);
        return wanted ? (Object) d : null;
    }

    private void skipArray(int elemType, long count) throws IOException {
        if (elemType == T_STRING) {
            for (long i = 0; i < count; i++) skipString();
        } else if (elemType == T_ARRAY) {
            for (long i = 0; i < count; i++) {
                int t = (int) u32();
                long c = u64();
                skipArray(t, c);
            }
        } else {
            skip(count * scalarSize(elemType));
        }
    }

    private static int scalarSize(int type) throws IOException {
        switch (type) {
            case T_U8: case T_I8: case T_BOOL: return 1;
            case T_U16: case T_I16: return 2;
            case T_U32: case T_I32: case T_F32: return 4;
            case T_U64: case T_I64: case T_F64: return 8;
            default: throw new IOException("Unknown GGUF type " + type);
        }
    }

    private double scalarAsDouble(int type) throws IOException {
        switch (type) {
            case T_U8: return readFully(1)[0] & 0xff;
            case T_I8: return readFully(1)[0];
            case T_BOOL: return readFully(1)[0] != 0 ? 1 : 0;
            case T_U16: { byte[] b = readFully(2); return (b[0] & 0xff) | ((b[1] & 0xff) << 8); }
            case T_I16: { byte[] b = readFully(2); return (short) ((b[0] & 0xff) | ((b[1] & 0xff) << 8)); }
            case T_U32: return u32();
            case T_I32: return (int) u32();
            case T_F32: return Float.intBitsToFloat((int) u32());
            case T_U64: case T_I64: return u64();
            case T_F64: return Double.longBitsToDouble(u64());
            default: throw new IOException("Unknown GGUF type " + type);
        }
    }

    private String string() throws IOException {
        long len = u64();
        if (len < 0 || len > MAX_STRING) throw new IOException("Corrupt GGUF (string length)");
        byte[] b = new byte[(int) len];
        fill(b, (int) len);
        return new String(b, StandardCharsets.UTF_8);
    }

    private void skipString() throws IOException {
        long len = u64();
        if (len < 0 || len > MAX_STRING) throw new IOException("Corrupt GGUF (string length)");
        skip(len);
    }

    private long u32() throws IOException {
        byte[] b = readFully(4);
        return (b[0] & 0xffL) | ((b[1] & 0xffL) << 8) | ((b[2] & 0xffL) << 16) | ((b[3] & 0xffL) << 24);
    }

    private long u64() throws IOException {
        byte[] b = readFully(8);
        long v = 0;
        for (int i = 7; i >= 0; i--) v = (v << 8) | (b[i] & 0xffL);
        return v;
    }

    private byte[] readFully(int n) throws IOException {
        fill(buf, n);
        return buf;
    }

    private void fill(byte[] b, int n) throws IOException {
        int off = 0;
        while (off < n) {
            int r = in.read(b, off, n - off);
            if (r < 0) throw new EOFException("Truncated GGUF header");
            off += r;
        }
    }

    private void skip(long n) throws IOException {
        while (n > 0) {
            long s = in.skip(n);
            if (s <= 0) {
                if (in.read() < 0) throw new EOFException("Truncated GGUF header");
                s = 1;
            }
            n -= s;
        }
    }

    private static String str(Object o) {
        return o instanceof String ? (String) o : null;
    }

    private static long num(Object o, long def) {
        if (o instanceof Double) return (long) (double) (Double) o;
        if (o instanceof long[] && ((long[]) o).length > 0) return ((long[]) o)[0];
        return def;
    }

    private static long maxOf(Object o) {
        if (o instanceof long[]) {
            long m = 0;
            for (long v : (long[]) o) m = Math.max(m, v);
            return m;
        }
        return num(o, 0);
    }

    private static long[] longs(Object o) {
        if (o instanceof long[]) return (long[]) o;
        if (o instanceof Double) return new long[]{(long) (double) (Double) o};
        return null;
    }
}
