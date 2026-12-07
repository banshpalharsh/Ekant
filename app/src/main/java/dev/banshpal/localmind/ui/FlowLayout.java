package dev.banshpal.localmind.ui;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/** Lays children out left to right and wraps to new lines; each line is centered. */
public final class FlowLayout extends ViewGroup {
    private final int hGap, vGap;

    public FlowLayout(Context c, int hGapPx, int vGapPx) {
        super(c);
        hGap = hGapPx;
        vGap = vGapPx;
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int maxW = MeasureSpec.getSize(wSpec) - getPaddingLeft() - getPaddingRight();
        int x = 0, y = 0, lineH = 0, widest = 0;
        for (int i = 0; i < getChildCount(); i++) {
            View ch = getChildAt(i);
            if (ch.getVisibility() == GONE) continue;
            ch.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
            int cw = ch.getMeasuredWidth(), chh = ch.getMeasuredHeight();
            if (x > 0 && x + cw > maxW) {
                y += lineH + vGap;
                x = 0;
                lineH = 0;
            }
            x += cw + hGap;
            widest = Math.max(widest, x - hGap);
            lineH = Math.max(lineH, chh);
        }
        int h = y + lineH + getPaddingTop() + getPaddingBottom();
        int w = MeasureSpec.getMode(wSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(wSpec) : widest + getPaddingLeft() + getPaddingRight();
        setMeasuredDimension(w, resolveSize(h, hSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int maxW = r - l - getPaddingLeft() - getPaddingRight();
        int i = 0, n = getChildCount(), y = getPaddingTop();
        while (i < n) {
            // collect one line
            int start = i, lineW = 0, lineH = 0;
            while (i < n) {
                View ch = getChildAt(i);
                if (ch.getVisibility() == GONE) { i++; continue; }
                int cw = ch.getMeasuredWidth();
                if (lineW > 0 && lineW + hGap + cw > maxW) break;
                lineW += (lineW > 0 ? hGap : 0) + cw;
                lineH = Math.max(lineH, ch.getMeasuredHeight());
                i++;
            }
            int x = getPaddingLeft() + Math.max(0, (maxW - lineW) / 2);
            for (int k = start; k < i; k++) {
                View ch = getChildAt(k);
                if (ch.getVisibility() == GONE) continue;
                int cw = ch.getMeasuredWidth(), chh = ch.getMeasuredHeight();
                ch.layout(x, y + (lineH - chh) / 2, x + cw, y + (lineH - chh) / 2 + chh);
                x += cw + hGap;
            }
            y += lineH + vGap;
        }
    }
}
