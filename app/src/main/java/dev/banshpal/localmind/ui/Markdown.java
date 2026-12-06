package dev.banshpal.localmind.ui;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

/** Small Markdown subset: fenced code, inline code, **bold**, # headings, bullets. */
public final class Markdown {
    private Markdown() {}

    public static CharSequence render(String src) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] lines = src.split("\n", -1);
        boolean inCode = false;
        int codeStart = 0;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            boolean last = i == lines.length - 1;
            if (line.trim().startsWith("```")) {
                if (!inCode) {
                    inCode = true;
                    codeStart = out.length();
                    String lang = line.trim().substring(3).trim();
                    if (!lang.isEmpty()) {
                        int s = out.length();
                        out.append(lang).append('\n');
                        out.setSpan(new ForegroundColorSpan(Ui.DIM), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                } else {
                    inCode = false;
                    styleCode(out, codeStart, out.length());
                }
                continue;
            }
            if (inCode) {
                out.append(line);
                if (!last) out.append('\n');
                continue;
            }
            int lineStart = out.length();
            int heading = 0;
            while (heading < line.length() && heading < 4 && line.charAt(heading) == '#') heading++;
            if (heading > 0 && heading < line.length() && line.charAt(heading) == ' ') {
                line = line.substring(heading + 1);
            } else {
                heading = 0;
            }
            String trimmed = line.trim();
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                int indent = line.indexOf(trimmed.charAt(0));
                line = repeat(' ', indent) + "• " + trimmed.substring(2);
            }
            appendInline(out, line);
            if (heading > 0) {
                out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(heading == 1 ? 1.25f : 1.12f), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (!last) out.append('\n');
        }
        if (inCode) styleCode(out, codeStart, out.length()); // still streaming
        return out;
    }

    private static void appendInline(SpannableStringBuilder out, String line) {
        int i = 0;
        while (i < line.length()) {
            if (line.startsWith("**", i)) {
                int end = line.indexOf("**", i + 2);
                if (end > i + 2) {
                    int s = out.length();
                    out.append(line, i + 2, end);
                    out.setSpan(new StyleSpan(Typeface.BOLD), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            if (line.charAt(i) == '`') {
                int end = line.indexOf('`', i + 1);
                if (end > i + 1) {
                    int s = out.length();
                    out.append(line, i + 1, end);
                    styleCode(out, s, out.length());
                    i = end + 1;
                    continue;
                }
            }
            out.append(line.charAt(i));
            i++;
        }
    }

    private static void styleCode(SpannableStringBuilder out, int s, int e) {
        if (e <= s) return;
        out.setSpan(new TypefaceSpan("monospace"), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new BackgroundColorSpan(Ui.CODE_BG), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        out.setSpan(new ForegroundColorSpan(0xFFB5F5EC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private static String repeat(char ch, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(ch);
        return sb.toString();
    }
}
