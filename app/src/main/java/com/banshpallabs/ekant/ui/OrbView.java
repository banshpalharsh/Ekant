package com.banshpallabs.ekant.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * The animated "orb": a glowing sphere with drifting light waves and two rotating rings.
 * Calm when idle, faster and pulsing while the model is busy.
 */
public final class OrbView extends View {
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final Path wave = new Path();
    private ValueAnimator anim;
    private float t;
    private boolean busy;
    private final boolean rings;
    private int lastW = -1;
    private RadialGradient glowShader, hlShader;
    private LinearGradient sphereShader;
    private SweepGradient ringShader;

    public OrbView(Context c, boolean withRings) {
        super(c);
        this.rings = withRings;
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setBusy(boolean b) {
        busy = b;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(6000);
        anim.setRepeatCount(ValueAnimator.INFINITE);
        anim.setInterpolator(new LinearInterpolator());
        final long[] last = {System.nanoTime()};
        anim.addUpdateListener(a -> {
            long now = System.nanoTime();
            float dt = Math.min(0.1f, (now - last[0]) / 1e9f);
            last[0] = now;
            t += dt * (busy ? 2.6f : 1f);
            invalidate();
        });
        anim.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (anim != null) anim.cancel();
        anim = null;
    }

    private void shaders(float cx, float cy, float r) {
        glowShader = new RadialGradient(cx, cy, r * 1.9f,
                new int[]{GlowBackground.withAlpha(Ui.ACCENT, 0x8c), GlowBackground.withAlpha(Ui.ACCENT, 0x26), GlowBackground.withAlpha(Ui.ACCENT, 0)},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        sphereShader = new LinearGradient(cx - r, cy - r, cx + r * 0.8f, cy + r,
                new int[]{Ui.ACCENT_LIGHT, Ui.ACCENT, Ui.ACCENT_DEEP}, new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP);
        hlShader = new RadialGradient(cx - r * 0.36f, cy - r * 0.5f, r * 0.9f,
                new int[]{0x99FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        ringShader = new SweepGradient(cx, cy,
                new int[]{GlowBackground.withAlpha(Ui.ACCENT_LIGHT, 0), GlowBackground.withAlpha(Ui.ACCENT_LIGHT, 0xD0), GlowBackground.withAlpha(Ui.ACCENT_LIGHT, 0)},
                new float[]{0f, 0.25f, 0.5f});
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) / 2f * (rings ? 0.52f : 0.9f);
        if (lastW != (int) w) {
            shaders(cx, cy, r);
            lastW = (int) w;
        }
        float pulse = busy ? 1f + 0.035f * (float) Math.sin(t * 5.0) : 1f + 0.012f * (float) Math.sin(t * 1.6);
        c.save();
        c.scale(pulse, pulse, cx, cy);

        if (rings) {
            fill.setColor(0xFFFFFFFF); // shaders use the paint alpha: reset what the waves left
            fill.setShader(glowShader);
            c.drawCircle(cx, cy, r * 1.9f, fill);
            ring.setShader(ringShader);
            ring.setStrokeWidth(Math.max(2f, r * 0.035f));
            c.save();
            c.rotate((t * 40f) % 360f, cx, cy);
            c.drawCircle(cx, cy, r * 1.3f, ring);
            c.restore();
            c.save();
            c.rotate((-t * 26f + 160f) % 360f, cx, cy);
            ring.setAlpha(140);
            c.drawCircle(cx, cy, r * 1.5f, ring);
            ring.setAlpha(255);
            c.restore();
        }

        fill.setColor(0xFFFFFFFF);
        fill.setShader(sphereShader);
        c.drawCircle(cx, cy, r, fill);

        clip.reset();
        clip.addCircle(cx, cy, r, Path.Direction.CW);
        c.save();
        c.clipPath(clip);
        fill.setShader(null);
        float[][] waves = {{0.15f, 0.0f, 0x38, 0.12f}, {0.38f, 1.7f, 0x28, 0.10f}, {-0.12f, 3.1f, 0x1f, 0.09f}};
        for (float[] wv : waves) {
            wave.reset();
            float base = cy + r * wv[0];
            float amp = r * wv[3];
            wave.moveTo(cx - r, base);
            for (int i = 0; i <= 40; i++) {
                float x = cx - r + (2 * r) * i / 40f;
                float y = base + amp * (float) Math.sin(i * 0.26 + wv[1] + t * (1.1 + wv[1] * 0.2));
                wave.lineTo(x, y);
            }
            wave.lineTo(cx + r, cy + r);
            wave.lineTo(cx - r, cy + r);
            wave.close();
            fill.setColor(((int) wv[2] << 24) | 0xFFFFFF);
            c.drawPath(wave, fill);
        }
        fill.setColor(0xFFFFFFFF);
        fill.setShader(hlShader);
        c.drawCircle(cx, cy, r, fill);
        c.restore();
        c.restore();
    }
}
