package dev.banshpal.localmind.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/** Tiny view toolkit so the app needs no AndroidX / Compose dependency. */
public final class Ui {
    private Ui() {}

    public static final int BG = 0xFF0B0F14;
    public static final int SURFACE = 0xFF121922;
    public static final int SURFACE2 = 0xFF1A2330;
    public static final int STROKE = 0xFF263244;
    public static final int TEXT = 0xFFE6EDF3;
    public static final int DIM = 0xFF8B98A8;
    public static final int ACCENT = 0xFF8B5CF6;
    public static final int ACCENT2 = 0xFF22D3EE;
    public static final int GOOD = 0xFF34D399;
    public static final int WARN = 0xFFFBBF24;
    public static final int BAD = 0xFFF87171;
    public static final int USER_BUBBLE = 0xFF3B2A78;
    public static final int CODE_BG = 0xFF0E141B;

    public static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable round(Context c, int color, float radiusDp, int strokeColor) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radiusDp));
        if (strokeColor != 0) g.setStroke(dp(c, 1), strokeColor);
        return g;
    }

    public static Drawable ripple(Context c, int color, float radiusDp, int strokeColor) {
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), round(c, color, radiusDp, strokeColor),
                round(c, 0xFFFFFFFF, radiusDp, 0));
    }

    public static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    public static TextView title(Context c, String s) {
        TextView t = text(c, s, 13, DIM, true);
        t.setAllCaps(true);
        t.setLetterSpacing(0.08f);
        t.setPadding(dp(c, 4), dp(c, 18), 0, dp(c, 8));
        return t;
    }

    public static LinearLayout vbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout hbox(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = vbox(c);
        l.setBackground(round(c, SURFACE, 16, STROKE));
        int p = dp(c, 14);
        l.setPadding(p, p, p, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(c, 10);
        l.setLayoutParams(lp);
        return l;
    }

    public static TextView button(Context c, String label, boolean primary) {
        TextView b = text(c, label, 14, primary ? 0xFFFFFFFF : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(c, primary ? ACCENT : SURFACE2, 12, primary ? 0 : STROKE));
        b.setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    public static TextView chip(Context c, String label, boolean selected) {
        TextView b = text(c, label, 13, selected ? 0xFFFFFFFF : TEXT, selected);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(c, selected ? ACCENT : SURFACE2, 20, selected ? 0 : STROKE));
        b.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(c, 6);
        b.setLayoutParams(lp);
        return b;
    }

    public static TextView badge(Context c, String label, int color) {
        TextView b = text(c, label, 11, color, true);
        b.setBackground(round(c, (color & 0x00FFFFFF) | 0x22000000, 8, (color & 0x00FFFFFF) | 0x66000000));
        b.setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 2));
        return b;
    }

    public static ProgressBar bar(Context c) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        p.setProgressTintList(ColorStateList.valueOf(ACCENT2));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(SURFACE2));
        return p;
    }

    public static EditText input(Context c, String hint, boolean multiline) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setHintTextColor(DIM);
        e.setTextColor(TEXT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        e.setBackground(round(c, SURFACE2, 14, STROKE));
        e.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        if (multiline) {
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
            e.setMaxLines(6);
        } else {
            e.setSingleLine(true);
        }
        return e;
    }

    public static Switch toggle(Context c, String label, boolean on) {
        Switch s = new Switch(c);
        s.setText(label);
        s.setTextColor(TEXT);
        s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        s.setChecked(on);
        s.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ACCENT, DIM}));
        s.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{0x998B5CF6, 0x55FFFFFF}));
        s.setPadding(0, dp(c, 6), 0, dp(c, 6));
        return s;
    }

    public static View space(Context c, int dpH) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, dpH)));
        return v;
    }

    public static LinearLayout.LayoutParams weight(float w) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, w);
    }

    public static LinearLayout.LayoutParams wrap(Context c, int leftMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(c, leftMarginDp);
        return lp;
    }

    public static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
    }

    public static void copy(Context c, String label, String text) {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, text));
        toast(c, "Copied");
    }
}
