package dev.banshpal.localmind.ui;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.LeadingMarginSpan;
import android.text.style.QuoteSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Markdown subset for chat replies. A reply is split into segments (prose and fenced code) so code
 * blocks can be rendered as separate cards with a Copy button; prose gets spans for headings,
 * bold, italic, inline code, lists, quotes, links and rules.
 */
public final class Markdown {
    private Markdown() {}

    /** Screen density, set once by MainActivity; list indents are given in dp. */
    public static float density = 2.75f;

    private static int px(float dp) {
        return Math.round(dp * density);
    }

    public static final class Segment {
        public final boolean code;
        public final String lang;
        public final String text;
        public final boolean closed;

        Segment(boolean code, String lang, String text, boolean closed) {
            this.code = code;
            this.lang = lang;
            this.text = text;
            this.closed = closed;
        }
    }

    public static List<Segment> segments(String src) {
        List<Segment> out = new ArrayList<>();
        String[] lines = src.split("\n", -1);
        StringBuilder cur = new StringBuilder();
        boolean inCode = false;
        String lang = "";
        String fence = "```";
        for (String line : lines) {
            String t = line.trim();
            if (!inCode && (t.startsWith("```") || t.startsWith("~~~"))) {
                if (cur.length() > 0) out.add(new Segment(false, "", trimEnd(cur), true));
                cur.setLength(0);
                inCode = true;
                fence = t.substring(0, 3);
                lang = t.substring(3).trim();
                continue;
            }
            if (inCode && t.startsWith(fence) && t.substring(3).trim().isEmpty()) {
                out.add(new Segment(true, lang, trimEnd(cur), true));
                cur.setLength(0);
                inCode = false;
                continue;
            }
            if (cur.length() > 0) cur.append('\n');
            cur.append(line);
        }
        if (inCode) out.add(new Segment(true, lang, trimEnd(cur), false));
        else if (cur.length() > 0 || out.isEmpty()) out.add(new Segment(false, "", trimEnd(cur), true));
        out.removeIf(s -> !s.code && s.text.trim().isEmpty());
        return out;
    }

    private static String trimEnd(StringBuilder sb) {
        int e = sb.length();
        while (e > 0 && (sb.charAt(e - 1) == '\n' || sb.charAt(e - 1) == ' ')) e--;
        int s = 0;
        while (s < e && sb.charAt(s) == '\n') s++;
        return sb.substring(s, e);
    }

    private static final Pattern NUMBERED = Pattern.compile("^(\\s*)(\\d{1,3})[.)]\\s+(.*)$");
    private static final Pattern LINK = Pattern.compile("\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\)");

    /** Renders a prose segment (no fences inside). */
    public static CharSequence render(String src) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        String[] lines = src.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            boolean last = i == lines.length - 1;
            int start = out.length();
            String trimmed = line.trim();

            if (trimmed.matches("^(-{3,}|\\*{3,}|_{3,})$")) {
                out.append("────────────");
                out.setSpan(new ForegroundColorSpan(Ui.STROKE), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (!last) out.append('\n');
                continue;
            }
            int heading = 0;
            while (heading < line.length() && heading < 6 && line.charAt(heading) == '#') heading++;
            if (heading > 0 && heading < line.length() && line.charAt(heading) == ' ') {
                appendInline(out, line.substring(heading + 1));
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(heading == 1 ? 1.3f : heading == 2 ? 1.18f : 1.08f), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (!last) out.append('\n');
                continue;
            }
            if (trimmed.startsWith(">")) {
                appendInline(out, trimmed.replaceFirst("^>\\s?", ""));
                out.setSpan(new QuoteSpan(Ui.STROKE), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new ForegroundColorSpan(Ui.DIM), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (!last) out.append('\n');
                continue;
            }
            if (trimmed.startsWith("|") && trimmed.endsWith("|") && trimmed.length() > 1) {
                if (trimmed.matches("^\\|?[\\s:|-]+\\|?$")) { // table separator row
                    if (!last && out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append('\n');
                    continue;
                }
                String row = trimmed.substring(1, trimmed.length() - 1).replace("|", "  │  ").trim();
                appendInline(out, row);
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(0.92f), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (!last) out.append('\n');
                continue;
            }
            int indent = line.length() - line.replaceAll("^\\s+", "").length();
            int level = Math.min(3, indent / 2);
            Matcher num = NUMBERED.matcher(line);
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+ ")) {
                String body = trimmed.substring(2);
                if (body.startsWith("[ ] ")) body = "☐ " + body.substring(4);
                else if (body.startsWith("[x] ") || body.startsWith("[X] ")) body = "☑ " + body.substring(4);
                else body = (level == 0 ? "•  " : "◦  ") + body;
                appendInline(out, body);
                out.setSpan(new LeadingMarginSpan.Standard(px(4 + level * 14), px(4 + level * 14 + 14)), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (!last) out.append('\n');
                continue;
            }
            if (num.matches()) {
                appendInline(out, num.group(2) + ".  " + num.group(3));
                out.setSpan(new LeadingMarginSpan.Standard(px(4 + level * 14), px(4 + level * 14 + 18)), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (!last) out.append('\n');
                continue;
            }
            appendInline(out, line);
            if (!last) out.append('\n');
        }
        return out;
    }

    private static void appendInline(SpannableStringBuilder out, String line) {
        Matcher lm = LINK.matcher(line);
        if (lm.find()) {
            // render "[label](url)" as "label" in accent color, keep the rest inline-formatted
            int pos = 0;
            lm.reset();
            while (lm.find()) {
                appendInlineNoLinks(out, line.substring(pos, lm.start()));
                int s = out.length();
                out.append(lm.group(1));
                out.setSpan(new ForegroundColorSpan(Ui.ACCENT2), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                pos = lm.end();
            }
            appendInlineNoLinks(out, line.substring(pos));
            return;
        }
        appendInlineNoLinks(out, line);
    }

    private static void appendInlineNoLinks(SpannableStringBuilder out, String line) {
        int i = 0;
        while (i < line.length()) {
            char ch = line.charAt(i);
            if ((line.startsWith("**", i) || line.startsWith("__", i))) {
                String m = line.substring(i, i + 2);
                int end = line.indexOf(m, i + 2);
                if (end > i + 2) {
                    int s = out.length();
                    appendInlineNoLinks(out, line.substring(i + 2, end));
                    out.setSpan(new StyleSpan(Typeface.BOLD), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            if (line.startsWith("~~", i)) {
                int end = line.indexOf("~~", i + 2);
                if (end > i + 2) {
                    int s = out.length();
                    out.append(line, i + 2, end);
                    out.setSpan(new StrikethroughSpan(), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            if ((ch == '*' || ch == '_') && i + 1 < line.length() && line.charAt(i + 1) != ' ' && line.charAt(i + 1) != ch
                    && (i == 0 || !Character.isLetterOrDigit(line.charAt(i - 1)))) {
                int end = line.indexOf(ch, i + 1);
                if (end > i + 1 && line.charAt(end - 1) != ' ' && (end + 1 >= line.length() || !Character.isLetterOrDigit(line.charAt(end + 1)))) {
                    int s = out.length();
                    out.append(line, i + 1, end);
                    out.setSpan(new StyleSpan(Typeface.ITALIC), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }
            if (ch == '`') {
                int end = line.indexOf('`', i + 1);
                if (end > i + 1) {
                    int s = out.length();
                    out.append(' ').append(line, i + 1, end).append(' ');
                    out.setSpan(new TypefaceSpan("monospace"), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new BackgroundColorSpan(Ui.SURFACE2), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new RelativeSizeSpan(0.92f), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }
            out.append(ch);
            i++;
        }
    }
}
