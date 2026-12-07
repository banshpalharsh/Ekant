package dev.banshpal.localmind.core;

/** Metadata read from a GGUF header. Everything needed to plan memory before loading. */
public final class GgufInfo {
    public long version;
    public long tensorCount;
    public String architecture = "unknown";
    public String name;
    public String sizeLabel;
    public int fileType = -1;
    public long contextLength;
    public int blockCount;
    public long embeddingLength;
    public long headCount;
    /** Per-layer KV head count (hybrid models such as LFM2 use 0 for conv layers). */
    public long[] headCountKv;
    public long keyLength;
    public long valueLength;
    public long slidingWindow;
    public String chatTemplate;
    public long fileSize;

    // mmproj (multimodal projector) files: general.architecture == "clip"
    public boolean clipVision;
    public boolean clipAudio;
    public String projectorType;

    public boolean isMmproj() {
        return "clip".equals(architecture);
    }

    public boolean hasChatTemplate() {
        return chatTemplate != null && !chatTemplate.isEmpty();
    }

    /** True when the chat template knows about thinking blocks (Qwen3, DeepSeek R1, ...). */
    public boolean supportsThinking() {
        if (chatTemplate == null) return false;
        return chatTemplate.contains("<think>") || chatTemplate.contains("enable_thinking")
                || chatTemplate.contains("reasoning_content");
    }

    public String displayName(String fallback) {
        if (name != null && !name.trim().isEmpty()) return name.trim();
        return fallback;
    }

    public String quantName() {
        return fileTypeName(fileType);
    }

    /**
     * Bytes of KV cache needed per context token.
     *
     * @param bytesPerElement 2.0 for f16, 1.0625 for q8_0, 0.5625 for q4_0
     */
    public double kvBytesPerToken(double bytesPerElement) {
        if (blockCount <= 0 || headCount <= 0) return 0;
        long kLen = keyLength > 0 ? keyLength : embeddingLength / headCount;
        long vLen = valueLength > 0 ? valueLength : embeddingLength / headCount;
        double total = 0;
        for (int i = 0; i < blockCount; i++) {
            long hkv;
            if (headCountKv == null || headCountKv.length == 0) {
                hkv = headCount;
            } else if (headCountKv.length == 1) {
                hkv = headCountKv[0];
            } else {
                hkv = i < headCountKv.length ? headCountKv[i] : headCountKv[headCountKv.length - 1];
            }
            total += hkv * (kLen + vLen) * bytesPerElement;
        }
        return total;
    }

    public static String fileTypeName(int t) {
        switch (t) {
            case 0: return "F32";
            case 1: return "F16";
            case 2: return "Q4_0";
            case 3: return "Q4_1";
            case 7: return "Q8_0";
            case 8: return "Q5_0";
            case 9: return "Q5_1";
            case 10: return "Q2_K";
            case 11: return "Q3_K_S";
            case 12: return "Q3_K_M";
            case 13: return "Q3_K_L";
            case 14: return "Q4_K_S";
            case 15: return "Q4_K_M";
            case 16: return "Q5_K_S";
            case 17: return "Q5_K_M";
            case 18: return "Q6_K";
            case 19: return "IQ2_XXS";
            case 20: return "IQ2_XS";
            case 21: return "Q2_K_S";
            case 22: return "IQ3_XS";
            case 23: return "IQ3_XXS";
            case 24: return "IQ1_S";
            case 25: return "IQ4_NL";
            case 26: return "IQ3_S";
            case 27: return "IQ3_M";
            case 28: return "IQ2_S";
            case 29: return "IQ2_M";
            case 30: return "IQ4_XS";
            case 31: return "IQ1_M";
            case 32: return "BF16";
            case 36: return "TQ1_0";
            case 37: return "TQ2_0";
            case 38: return "MXFP4";
            default: return t < 0 ? "?" : "type " + t;
        }
    }
}
