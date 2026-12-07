package dev.banshpal.localmind.core.files;

import java.util.ArrayList;
import java.util.List;

import dev.banshpal.localmind.core.MemoryPlanner;

/** Splits long text into pieces that each fit a token budget, preferring paragraph boundaries. */
public final class Chunker {
    private Chunker() {}

    public static List<String> split(String text, int maxTokens) {
        List<String> out = new ArrayList<>();
        int maxChars = Math.max(200, (int) (maxTokens * 3.3));
        String[] paras = text.split("\n\n");
        StringBuilder cur = new StringBuilder();
        for (String p : paras) {
            if (p.length() > maxChars) {
                flush(out, cur);
                // hard-split very long paragraphs on line or sentence boundaries
                int i = 0;
                while (i < p.length()) {
                    int end = Math.min(p.length(), i + maxChars);
                    if (end < p.length()) {
                        int nl = p.lastIndexOf('\n', end);
                        int dot = p.lastIndexOf(". ", end);
                        int cut = Math.max(nl, dot + 1);
                        if (cut > i + maxChars / 2) end = cut;
                    }
                    out.add(p.substring(i, end).trim());
                    i = end;
                }
                continue;
            }
            if (cur.length() + p.length() + 2 > maxChars) flush(out, cur);
            if (cur.length() > 0) cur.append("\n\n");
            cur.append(p);
        }
        flush(out, cur);
        out.removeIf(String::isEmpty);
        return out;
    }

    private static void flush(List<String> out, StringBuilder cur) {
        if (cur.length() > 0) {
            out.add(cur.toString().trim());
            cur.setLength(0);
        }
    }

    public static int tokens(String s) {
        return MemoryPlanner.estimateTokens(s);
    }
}
