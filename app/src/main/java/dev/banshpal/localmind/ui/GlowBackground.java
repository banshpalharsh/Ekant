package dev.banshpal.localmind.ui;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/** App background: base color with two soft accent glows (top centre, right middle). */
public final class GlowBackground extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private RadialGradient top, side;

    @Override
    protected void onBoundsChange(Rect b) {
        float w = b.width(), h = b.height();
        int a1 = Ui.dark ? 0x52 : 0x30, a2 = Ui.dark ? 0x29 : 0x1c;
        top = new RadialGradient(w * 0.5f, -h * 0.02f, Math.max(w * 0.95f, 1f),
                new int[]{withAlpha(Ui.ACCENT, a1), withAlpha(Ui.ACCENT, 0)}, null, Shader.TileMode.CLAMP);
        side = new RadialGradient(w * 1.02f, h * 0.62f, Math.max(w * 0.62f, 1f),
                new int[]{withAlpha(Ui.ACCENT_END, a2), withAlpha(Ui.ACCENT_END, 0)}, null, Shader.TileMode.CLAMP);
    }

    static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        c.drawColor(Ui.BG);
        if (top == null) onBoundsChange(b);
        paint.setShader(top);
        c.drawRect(b, paint);
        paint.setShader(side);
        c.drawRect(b, paint);
    }

    @Override
    public void setAlpha(int alpha) {}

    @Override
    public void setColorFilter(ColorFilter cf) {}

    @Override
    public int getOpacity() {
        return PixelFormat.OPAQUE;
    }
}
