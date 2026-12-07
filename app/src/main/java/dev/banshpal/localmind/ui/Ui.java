package dev.banshpal.localmind.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import dev.banshpal.localmind.core.MemoryPlanner;

/** Tiny view toolkit + theme, so the app needs no AndroidX / Compose dependency. */
public final class Ui {
    private Ui() {}

    // Theme colors (set by applyTheme before any view is built)
    public static boolean dark = true;
    public static int BG, SURFACE, SURFACE2, STROKE, TEXT, DIM, ACCENT, ACCENT2, GOOD, WARN, BAD,
            USER_BUBBLE, CODE_BG, CODE_TEXT, DRAWER, ON_ACCENT;

    static {
        setColors(true);
    }

    /** @param pref 0 = follow system, 1 = dark, 2 = light */
    public static void applyTheme(Context c, int pref) {
        boolean sysDark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        setColors(pref == 1 || (pref == 0 && sysDark));
    }

    private static void setColors(boolean d) {
        dark = d;
        if (d) {
            BG = 0xFF171717; SURFACE = 0xFF212121; SURFACE2 = 0xFF2C2C2C; STROKE = 0xFF363636;
            TEXT = 0xFFECECEC; DIM = 0xFF9B9B9B; ACCENT = 0xFF8B5CF6; ACCENT2 = 0xFF22D3EE;
            GOOD = 0xFF34D399; WARN = 0xFFFBBF24; BAD = 0xFFF87171; USER_BUBBLE = 0xFF2F2F2F;
            CODE_BG = 0xFF0E0E0E; CODE_TEXT = 0xFFE5E7EB; DRAWER = 0xFF1B1B1B; ON_ACCENT = 0xFFFFFFFF;
        } else {
            BG = 0xFFFFFFFF; SURFACE = 0xFFF7F7F8; SURFACE2 = 0xFFEDEDF0; STROKE = 0xFFE2E2E6;
            TEXT = 0xFF1C1C1E; DIM = 0xFF6B6B70; ACCENT = 0xFF7C3AED; ACCENT2 = 0xFF0E7490;
            GOOD = 0xFF047857; WARN = 0xFFB45309; BAD = 0xFFDC2626; USER_BUBBLE = 0xFFF0F0F3;
            CODE_BG = 0xFFF3F4F6; CODE_TEXT = 0xFF1F2937; DRAWER = 0xFFF9F9FA; ON_ACCENT = 0xFFFFFFFF;
        }
    }

    public static int fitColor(MemoryPlanner.Fit f) {
        switch (f) {
            case GREAT: return GOOD;
            case OK: return ACCENT2;
            case TIGHT: return WARN;
            default: return BAD;
        }
    }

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
        return new RippleDrawable(ColorStateList.valueOf(dark ? 0x22FFFFFF : 0x1A000000), round(c, color, radiusDp, strokeColor),
                round(c, 0xFFFFFFFF, radiusDp, 0));
    }

    /** Transparent background with a ripple, for list rows. */
    public static Drawable rowRipple(Context c, float radiusDp) {
        return ripple(c, 0x00000000, radiusDp, 0);
    }

    public static TextView text(Context c, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.2f);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    public static TextView oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    public static TextView title(Context c, String s) {
        TextView t = text(c, s, 12, DIM, true);
        t.setAllCaps(true);
        t.setLetterSpacing(0.06f);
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
        TextView b = text(c, label, 14, primary ? ON_ACCENT : TEXT, true);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(c, primary ? ACCENT : SURFACE2, 20, primary ? 0 : STROKE));
        b.setPadding(dp(c, 16), dp(c, 9), dp(c, 16), dp(c, 9));
        b.setClickable(true);
        b.setFocusable(true);
        return b;
    }

    public static TextView chip(Context c, String label, boolean selected) {
        TextView b = text(c, label, 13, selected ? ON_ACCENT : TEXT, selected);
        b.setGravity(Gravity.CENTER);
        b.setBackground(ripple(c, selected ? ACCENT : SURFACE2, 18, selected ? 0 : STROKE));
        b.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(c, 6);
        b.setLayoutParams(lp);
        return b;
    }

    public static TextView badge(Context c, String label, int color) {
        TextView b = text(c, label, 11, color, true);
        b.setBackground(round(c, (color & 0x00FFFFFF) | (dark ? 0x22000000 : 0x18000000), 8, (color & 0x00FFFFFF) | 0x55000000));
        b.setPadding(dp(c, 8), dp(c, 2), dp(c, 8), dp(c, 2));
        return b;
    }

    public static ImageView icon(Context c, int res, int color, int sizeDp) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(color));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    /** Round, borderless icon button (48dp touch target). */
    public static ImageView iconButton(Context c, int res, int color, String description) {
        ImageView v = new ImageView(c);
        v.setImageResource(res);
        v.setImageTintList(ColorStateList.valueOf(color));
        int p = dp(c, 12);
        v.setPadding(p, p, p, p);
        v.setBackground(ripple(c, 0x00000000, 24, 0));
        v.setContentDescription(description);
        v.setClickable(true);
        v.setFocusable(true);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 48), dp(c, 48)));
        return v;
    }

    public static ProgressBar bar(Context c) {
        ProgressBar p = new ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        p.setProgressTintList(ColorStateList.valueOf(ACCENT));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(SURFACE2));
        return p;
    }

    public static ProgressBar spinner(Context c, int sizeDp) {
        ProgressBar p = new ProgressBar(c);
        p.setIndeterminateTintList(ColorStateList.valueOf(DIM));
        p.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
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
        s.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{ACCENT, dark ? 0xFFBDBDBD : 0xFFFFFFFF}));
        s.setTrackTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}},
                new int[]{(ACCENT & 0x00FFFFFF) | 0x99000000, dark ? 0x55FFFFFF : 0x33000000}));
        s.setPadding(0, dp(c, 6), 0, dp(c, 6));
        return s;
    }

    public static View divider(Context c) {
        View v = new View(c);
        v.setBackgroundColor(STROKE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(c, 0.7f)));
        v.setLayoutParams(lp);
        return v;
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

    public static LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /** Top bar with a back arrow and a title, for secondary screens. */
    public static LinearLayout appBar(Activity a, String title, Runnable onBack) {
        LinearLayout bar = hbox(a);
        bar.setPadding(dp(a, 4), dp(a, 4), dp(a, 12), dp(a, 4));
        ImageView back = iconButton(a, dev.banshpal.localmind.R.drawable.ic_back, TEXT, "Back");
        back.setOnClickListener(v -> onBack.run());
        bar.addView(back);
        TextView t = text(a, title, 19, TEXT, true);
        t.setPadding(dp(a, 4), 0, 0, 0);
        bar.addView(t, weight(1));
        return bar;
    }

    public static AlertDialog.Builder dialog(Context c) {
        return new AlertDialog.Builder(c, dark ? android.R.style.Theme_Material_Dialog_Alert : android.R.style.Theme_Material_Light_Dialog_Alert);
    }

    // ---- bottom sheets --------------------------------------------------------------------------

    /** Shows content in a bottom sheet (slides up, rounded top, dismiss on outside tap). */
    public static Dialog sheet(Activity a, View content) {
        Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView sv = new ScrollView(a);
        LinearLayout wrap = vbox(a);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(dark ? 0xFF212121 : 0xFFFFFFFF);
        float r = dp(a, 22);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        wrap.setBackground(bg);
        wrap.setPadding(0, dp(a, 8), 0, dp(a, 16));
        View handle = new View(a);
        handle.setBackground(round(a, STROKE, 3, 0));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(a, 36), dp(a, 4));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        hl.bottomMargin = dp(a, 8);
        wrap.addView(handle, hl);
        wrap.addView(content, matchWrap());
        // keep the last row above the navigation bar when the dialog window is edge-to-edge
        final int basePad = dp(a, 16);
        wrap.setOnApplyWindowInsetsListener((v, ins) -> {
            int b = android.os.Build.VERSION.SDK_INT >= 30
                    ? ins.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                    : ins.getSystemWindowInsetBottom();
            v.setPadding(0, dp(a, 8), 0, basePad + b);
            return ins;
        });
        sv.addView(wrap);
        sv.setBackground(bg);
        d.setContentView(sv);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setWindowAnimations(android.R.style.Animation_InputMethod);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.45f);
            int maxH = (int) (a.getResources().getDisplayMetrics().heightPixels * 0.85);
            sv.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            sv.post(() -> {
                if (sv.getHeight() > maxH) w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, maxH);
            });
        }
        d.setCanceledOnTouchOutside(true);
        d.show();
        return d;
    }

    public static TextView sheetTitle(Context c, String s) {
        TextView t = text(c, s, 17, TEXT, true);
        t.setPadding(dp(c, 20), dp(c, 6), dp(c, 20), dp(c, 10));
        return t;
    }

    /** A sheet row: icon, title, optional subtitle, optional trailing view. */
    public static LinearLayout sheetRow(Context c, int iconRes, String title, String subtitle, boolean enabled, View trailing) {
        LinearLayout row = hbox(c);
        row.setPadding(dp(c, 20), dp(c, 12), dp(c, 16), dp(c, 12));
        row.setBackground(rowRipple(c, 0));
        if (iconRes != 0) {
            ImageView ic = icon(c, iconRes, enabled ? TEXT : DIM, 22);
            row.addView(ic);
        }
        LinearLayout col = vbox(c);
        col.setPadding(iconRes != 0 ? dp(c, 16) : 0, 0, 0, 0);
        TextView t = text(c, title, 15, enabled ? TEXT : DIM, true);
        col.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) col.addView(text(c, subtitle, 12.5f, DIM, false));
        row.addView(col, weight(1));
        if (trailing != null) row.addView(trailing);
        row.setEnabled(enabled);
        row.setClickable(enabled);
        row.setAlpha(enabled ? 1f : 0.75f);
        return row;
    }

    public static void toast(Context c, String msg) {
        Toast.makeText(c, msg, Toast.LENGTH_SHORT).show();
    }

    public static void copy(Context c, String label, String text) {
        ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, text));
        if (android.os.Build.VERSION.SDK_INT < 33) toast(c, "Copied"); // Android 13+ shows its own confirmation
    }
}
