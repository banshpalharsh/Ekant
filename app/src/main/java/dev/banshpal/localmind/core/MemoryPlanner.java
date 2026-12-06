package dev.banshpal.localmind.core;

/**
 * Decides whether a model fits the phone and how much context it can afford.
 *
 * Model weights are memory-mapped, so Android can page them out, but if weights plus KV cache
 * exceed physical RAM the phone thrashes and generation speed collapses. The planner keeps the
 * total under a share of physical RAM.
 */
public final class MemoryPlanner {
    private MemoryPlanner() {}

    public static final long MB = 1024L * 1024;
    public static final long GB = 1024L * MB;
    /** Runtime buffers, compute graph and the engine process itself. */
    public static final long OVERHEAD = 350 * MB;

    public enum Fit {
        GREAT("Runs great", 0xFF34D399),
        OK("Should run", 0xFF60A5FA),
        TIGHT("Tight on RAM", 0xFFFBBF24),
        TOO_BIG("Too big for this phone", 0xFFF87171);

        public final String label;
        public final int color;

        Fit(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    public static double bytesPerKvElement(boolean quantizedKv) {
        return quantizedKv ? 34.0 / 32.0 : 2.0; // q8_0 block = 32 values in 34 bytes
    }

    public static long kvBytes(GgufInfo info, int ctx, boolean quantizedKv) {
        if (info == null) return 0;
        return (long) (info.kvBytesPerToken(bytesPerKvElement(quantizedKv)) * ctx);
    }

    /** Rough KV estimate when only the file size is known (catalog / Hugging Face listings). */
    public static long kvBytesGuess(long fileSize, int ctx, boolean quantizedKv) {
        // Small dense models use about 2-3% of their weight size per 1K context at f16.
        double perK = fileSize * 0.028 * (quantizedKv ? 0.53 : 1.0);
        return (long) (perK * ctx / 1024.0);
    }

    public static long need(long fileSize, GgufInfo info, int ctx, boolean quantizedKv) {
        long kv = info != null && info.blockCount > 0 ? kvBytes(info, ctx, quantizedKv)
                : kvBytesGuess(fileSize, ctx, quantizedKv);
        return fileSize + kv + OVERHEAD;
    }

    public static Fit fit(long need, long totalRam) {
        if (totalRam <= 0) return Fit.OK;
        double r = (double) need / totalRam;
        if (r <= 0.35) return Fit.GREAT;
        if (r <= 0.50) return Fit.OK;
        if (r <= 0.65) return Fit.TIGHT;
        return Fit.TOO_BIG;
    }

    /**
     * Largest context (power-of-two steps from 512) that keeps the total within 55% of RAM,
     * capped by the preset's wish and the model's trained context.
     */
    public static int bestContext(long fileSize, GgufInfo info, int wanted, long totalRam, boolean quantizedKv) {
        int cap = wanted;
        if (info != null && info.contextLength > 0) cap = (int) Math.min(cap, info.contextLength);
        long budget = (long) (totalRam * 0.55);
        int best = 512;
        for (int c = 512; c <= cap; c *= 2) {
            if (need(fileSize, info, c, quantizedKv) <= budget) best = c;
            else break;
        }
        if (cap > best && cap < best * 2 && need(fileSize, info, cap, quantizedKv) <= budget) best = cap;
        return best;
    }

    /** Biggest model file that still gets a GREAT/OK rating at 4K context. */
    public static long maxComfortableModel(long totalRam) {
        // need = size + ~6% kv at 4K + overhead <= 0.5 * RAM
        return (long) Math.max(0, (totalRam * 0.50 - OVERHEAD) / 1.06);
    }

    public static String human(long bytes) {
        if (bytes >= GB) return String.format(java.util.Locale.US, "%.1f GB", bytes / (double) GB);
        if (bytes >= MB) return String.format(java.util.Locale.US, "%.0f MB", bytes / (double) MB);
        return String.format(java.util.Locale.US, "%d KB", Math.max(1, bytes / 1024));
    }

    /** Rough token estimate (no tokenizer needed): ~3.3 chars/token for English and code. */
    public static int estimateTokens(String s) {
        if (s == null || s.isEmpty()) return 0;
        return (int) Math.ceil(s.length() / 3.3) + 4;
    }
}
