package com.banshpallabs.ekant.ui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.banshpallabs.ekant.R;
import com.banshpallabs.ekant.core.chat.Attachment;

/** Chat message views: user bubble with attachments, assistant reply with thinking + code cards. */
final class MessageViews {
    private MessageViews() {}

    static int dp(Context c, float v) {
        return Ui.dp(c, v);
    }

    static void roundClip(View v, float radiusDp) {
        final float r = dp(v.getContext(), radiusDp);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
        v.setClipToOutline(true);
    }

    static void ovalClip(View v) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        v.setClipToOutline(true);
    }

    /** Thumbnail for an image attachment (decoded small). */
    static ImageView thumbnail(Context c, byte[] jpeg, int maxDp) {
        ImageView iv = new ImageView(c);
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        int target = dp(c, maxDp);
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= target) s *= 2;
        BitmapFactory.Options o2 = new BitmapFactory.Options();
        o2.inSampleSize = s;
        Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o2);
        if (b != null) iv.setImageBitmap(b);
        iv.setAdjustViewBounds(true);
        iv.setMaxWidth(target);
        iv.setMaxHeight(target);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        roundClip(iv, 14);
        return iv;
    }

    /** Compact file card: icon tile + name + subtitle. */
    static LinearLayout fileCard(Context c, Attachment a, View trailing) {
        LinearLayout card = Ui.hbox(c);
        card.setBackground(Ui.round(c, Ui.SURFACE, 14, Ui.STROKE));
        card.setPadding(dp(c, 8), dp(c, 8), dp(c, trailing == null ? 14 : 4), dp(c, 8));
        TextView tile = Ui.text(c, a.icon(), 18, Ui.TEXT, false);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(Ui.round(c, Ui.SURFACE2, 10, 0));
        card.addView(tile, new LinearLayout.LayoutParams(dp(c, 38), dp(c, 38)));
        LinearLayout col = Ui.vbox(c);
        col.setPadding(dp(c, 10), 0, 0, 0);
        col.addView(Ui.oneLine(Ui.text(c, a.name, 13.5f, Ui.TEXT, true)));
        TextView sub = Ui.oneLine(Ui.text(c, a.subtitle(), 11.5f, Ui.DIM, false));
        col.addView(sub);
        card.addView(col, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        col.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (trailing != null) card.addView(trailing);
        return card;
    }

    // =========================================================================================
    // Assistant reply
    // =========================================================================================

    static final class Assistant {
        final Context c;
        final LinearLayout root;
        final OrbView orb;
        final TextView label;
        String modelName = "";
        final LinearLayout thinkHead;
        final TextView thinkLabel;
        final ImageView thinkChevron;
        final TextView thinkBody;
        final LinearLayout stageRow;
        final TextView stageText;
        final ProgressBar stageBar;
        final TextView typing;
        final LinearLayout body;
        final TextView error;
        final LinearLayout actions;
        final ImageView copyBtn;
        final ImageView speakBtn;
        final ImageView retryBtn;
        final ImageView shareBtn;
        final ImageView upBtn;
        final ImageView downBtn;
        final TextView stats;
        private final List<View> segViews = new ArrayList<>();
        private final List<Boolean> segIsCode = new ArrayList<>();
        private final Handler h = new Handler(Looper.getMainLooper());
        private ValueAnimator typingAnim;
        private boolean thinkExpanded;
        final StringBuilder content = new StringBuilder();
        final StringBuilder reasoning = new StringBuilder();
        long thinkStart, thinkMs;
        private boolean renderPending;
        Runnable onRendered;

        Assistant(Context c) {
            this.c = c;
            root = Ui.vbox(c);
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.topMargin = dp(c, 18);
            root.setLayoutParams(lp);

            LinearLayout header = Ui.hbox(c);
            header.setPadding(0, 0, 0, dp(c, 6));
            orb = new OrbView(c, false);
            orb.setBusy(true);
            header.addView(orb, new LinearLayout.LayoutParams(dp(c, 22), dp(c, 22)));
            label = Ui.oneLine(Ui.text(c, "Thinking…", 13, Ui.DIM, true));
            label.setPadding(dp(c, 8), 0, 0, 0);
            header.addView(label, Ui.weight(1));
            root.addView(header, Ui.matchWrap());

            thinkHead = Ui.hbox(c);
            thinkHead.setPadding(0, dp(c, 2), dp(c, 8), dp(c, 6));
            thinkHead.addView(Ui.icon(c, R.drawable.ic_thinking, Ui.DIM, 16));
            thinkLabel = Ui.text(c, "Thinking…", 13.5f, Ui.DIM, true);
            thinkLabel.setPadding(dp(c, 6), 0, dp(c, 2), 0);
            thinkHead.addView(thinkLabel);
            thinkChevron = Ui.icon(c, R.drawable.ic_chevron_right, Ui.DIM, 16);
            thinkHead.addView(thinkChevron);
            thinkHead.setVisibility(View.GONE);
            thinkHead.setOnClickListener(v -> {
                userToggled = true;
                thinkExpanded = !thinkExpanded;
                updateThinking();
            });
            root.addView(thinkHead, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

            thinkBody = Ui.text(c, "", 13.5f, Ui.DIM, false);
            thinkBody.setPadding(dp(c, 12), dp(c, 2), 0, dp(c, 10));
            thinkBody.setBackground(leftRule(c));
            thinkBody.setVisibility(View.GONE);
            thinkBody.setTextIsSelectable(true);
            root.addView(thinkBody);

            stageRow = Ui.vbox(c);
            stageText = Ui.text(c, "", 13, Ui.DIM, false);
            stageBar = Ui.bar(c);
            stageRow.addView(stageText);
            LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 6));
            bl.topMargin = dp(c, 6);
            bl.bottomMargin = dp(c, 8);
            stageRow.addView(stageBar, bl);
            stageRow.setVisibility(View.GONE);
            root.addView(stageRow);

            typing = Ui.text(c, "", 1, Ui.DIM, false);
            typing.setPadding(0, 0, 0, 0);
            typing.setVisibility(View.GONE);
            root.addView(typing);
            typingAnim = ValueAnimator.ofFloat(0.25f, 1f);
            typingAnim.setDuration(650);
            typingAnim.setRepeatMode(ValueAnimator.REVERSE);
            typingAnim.setRepeatCount(ValueAnimator.INFINITE);
            typingAnim.addUpdateListener(an -> label.setAlpha((Float) an.getAnimatedValue()));
            typingAnim.start();

            body = Ui.vbox(c);
            root.addView(body, Ui.matchWrap());

            error = Ui.text(c, "", 14, Ui.BAD, false);
            error.setVisibility(View.GONE);
            error.setPadding(0, dp(c, 4), 0, 0);
            root.addView(error);

            actions = Ui.hbox(c);
            actions.setPadding(0, dp(c, 4), 0, 0);
            copyBtn = smallIcon(c, R.drawable.ic_copy, "Copy");
            speakBtn = smallIcon(c, R.drawable.ic_speaker, "Read aloud");
            retryBtn = smallIcon(c, R.drawable.ic_retry, "Regenerate");
            shareBtn = smallIcon(c, R.drawable.ic_share, "Share");
            upBtn = smallIcon(c, R.drawable.ic_thumb_up, "Good response");
            downBtn = smallIcon(c, R.drawable.ic_thumb_down, "Bad response or report");
            stats = Ui.oneLine(Ui.text(c, "", 11.5f, Ui.DIM, false));
            stats.setPadding(dp(c, 6), 0, 0, 0);
            stats.setGravity(Gravity.END);
            actions.addView(copyBtn);
            actions.addView(speakBtn);
            actions.addView(retryBtn);
            actions.addView(shareBtn);
            actions.addView(upBtn);
            actions.addView(downBtn);
            actions.addView(stats, Ui.weight(1));
            actions.setVisibility(View.GONE);
            root.addView(actions);
        }

        static ImageView smallIcon(Context c, int res, String desc) {
            ImageView v = Ui.iconButton(c, res, Ui.DIM, desc);
            int p = dp(c, 8);
            v.setPadding(p, p, p, p);
            v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 36), dp(c, 36)));
            return v;
        }

        private static android.graphics.drawable.Drawable leftRule(Context c) {
            android.graphics.drawable.GradientDrawable line = new android.graphics.drawable.GradientDrawable();
            line.setColor(Ui.STROKE);
            android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{line});
            ld.setLayerWidth(0, dp(c, 2));
            ld.setLayerGravity(0, Gravity.START | Gravity.FILL_VERTICAL);
            return ld;
        }

        // ---- streaming updates (any thread) ----

        void appendReasoning(String d) {
            synchronized (this) {
                if (reasoning.length() == 0) thinkStart = System.currentTimeMillis();
                reasoning.append(d);
            }
            schedule();
        }

        void appendContent(String d) {
            synchronized (this) {
                if (content.length() == 0 && thinkStart > 0 && thinkMs == 0) thinkMs = System.currentTimeMillis() - thinkStart;
                content.append(d);
            }
            schedule();
        }

        void stage(String text, int step, int steps) {
            h.post(() -> {
                if (text == null || text.isEmpty()) {
                    stageRow.setVisibility(View.GONE);
                    return;
                }
                stageRow.setVisibility(View.VISIBLE);
                stageText.setText(text);
                stageBar.setProgress(steps > 0 ? step * 1000 / steps : 0);
            });
        }

        void promptProgress(int processed, int total, int cached) {
            h.post(() -> {
                if (content.length() > 0 || reasoning.length() > 0 || total < 400) return;
                stageRow.setVisibility(View.VISIBLE);
                int pct = total > 0 ? Math.min(100, Math.round(100f * processed / total)) : 0;
                stageText.setText(String.format(Locale.US, "Reading your message… %d%%%s", pct,
                        cached > 0 ? "  (" + cached + " tokens from cache)" : ""));
                stageBar.setProgress(pct * 10);
            });
        }

        private void schedule() {
            h.post(() -> {
                if (renderPending) return;
                renderPending = true;
                h.postDelayed(() -> {
                    renderPending = false;
                    render(false);
                }, 50);
            });
        }

        // ---- rendering (main thread) ----

        void render(boolean done) {
            String ct, rs;
            synchronized (this) {
                ct = content.toString();
                rs = reasoning.toString();
            }
            if (!ct.isEmpty() || done) stopBusy();
            else if (!rs.isEmpty()) label.setText("Thinking…");
            if (!ct.isEmpty() || !rs.isEmpty()) stageRow.setVisibility(View.GONE);
            if (!rs.isEmpty()) {
                thinkHead.setVisibility(View.VISIBLE);
                if (!done && ct.isEmpty()) thinkLabel.setText("Thinking…");
                else {
                    long ms = thinkMs > 0 ? thinkMs : 0;
                    thinkLabel.setText(ms > 0 ? String.format(Locale.US, "Thought for %ds", Math.max(1, Math.round(ms / 1000.0))) : "Thoughts");
                }
                thinkBody.setText(rs.trim());
                if (!done && ct.isEmpty()) thinkExpanded = true;
                else if (done && thinkExpanded && !userToggled) thinkExpanded = false;
                updateThinking();
            }
            renderSegments(ct);
            if (onRendered != null) onRendered.run();
        }

        private boolean userToggled;

        private void updateThinking() {
            thinkBody.setVisibility(thinkExpanded ? View.VISIBLE : View.GONE);
            thinkChevron.setRotation(thinkExpanded ? 90 : 0);
        }

        private void renderSegments(String text) {
            List<Markdown.Segment> segs = Markdown.segments(text);
            for (int i = 0; i < segs.size(); i++) {
                Markdown.Segment s = segs.get(i);
                if (i < segViews.size() && segIsCode.get(i) == s.code) {
                    update(segViews.get(i), s);
                } else {
                    while (segViews.size() > i) {
                        body.removeView(segViews.remove(segViews.size() - 1));
                        segIsCode.remove(segIsCode.size() - 1);
                    }
                    View v = s.code ? codeCard(s) : prose();
                    update(v, s);
                    segViews.add(v);
                    segIsCode.add(s.code);
                    body.addView(v);
                }
            }
            while (segViews.size() > segs.size()) {
                body.removeView(segViews.remove(segViews.size() - 1));
                segIsCode.remove(segIsCode.size() - 1);
            }
        }

        private TextView prose() {
            TextView t = Ui.text(c, "", 16, Ui.TEXT, false);
            t.setLineSpacing(dp(c, 3), 1.12f);
            t.setTextIsSelectable(true);
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.bottomMargin = dp(c, 8);
            t.setLayoutParams(lp);
            return t;
        }

        private View codeCard(Markdown.Segment s) {
            LinearLayout card = Ui.vbox(c);
            card.setBackground(Ui.round(c, Ui.CODE_BG, 12, Ui.STROKE));
            LinearLayout.LayoutParams lp = Ui.matchWrap();
            lp.topMargin = dp(c, 2);
            lp.bottomMargin = dp(c, 10);
            card.setLayoutParams(lp);
            LinearLayout head = Ui.hbox(c);
            head.setPadding(dp(c, 12), dp(c, 2), dp(c, 4), dp(c, 2));
            TextView lang = Ui.text(c, s.lang.isEmpty() ? "code" : s.lang, 12, Ui.DIM, true);
            head.addView(lang, Ui.weight(1));
            LinearLayout copy = Ui.hbox(c);
            copy.setPadding(dp(c, 8), dp(c, 6), dp(c, 8), dp(c, 6));
            copy.setBackground(Ui.rowRipple(c, 8));
            copy.addView(Ui.icon(c, R.drawable.ic_copy, Ui.DIM, 15));
            TextView cl = Ui.text(c, " Copy", 12, Ui.DIM, true);
            copy.addView(cl);
            head.addView(copy);
            card.addView(head);
            card.addView(Ui.divider(c));
            HorizontalScrollView hs = new HorizontalScrollView(c);
            hs.setHorizontalScrollBarEnabled(false);
            TextView code = new TextView(c);
            code.setTypeface(Typeface.MONOSPACE);
            code.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            code.setTextColor(Ui.CODE_TEXT);
            code.setLineSpacing(0, 1.2f);
            code.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 12));
            hs.addView(code);
            card.addView(hs);
            card.setTag(code);
            copy.setOnClickListener(v -> {
                Ui.copy(c, "code", code.getText().toString());
                cl.setText(" Copied");
                h.postDelayed(() -> cl.setText(" Copy"), 1500);
            });
            return card;
        }

        private void update(View v, Markdown.Segment s) {
            if (s.code) {
                TextView code = (TextView) v.getTag();
                if (!code.getText().toString().equals(s.text)) code.setText(s.text);
            } else {
                ((TextView) v).setText(Markdown.render(s.text));
            }
        }

        void finish(String finalContent, String finalReasoning, long thinkMillis, String statsShort) {
            synchronized (this) {
                content.setLength(0);
                content.append(finalContent);
                reasoning.setLength(0);
                reasoning.append(finalReasoning);
                if (thinkMillis > 0) thinkMs = thinkMillis;
            }
            render(true);
            stageRow.setVisibility(View.GONE);
            actions.setVisibility(View.VISIBLE);
            stats.setText(statsShort);
            if (finalContent.isEmpty() && finalReasoning.isEmpty() && error.getVisibility() != View.VISIBLE) {
                showError("No reply. Try again, or pick another model.");
            }
        }

        private void stopBusy() {
            typing.setVisibility(View.GONE);
            if (typingAnim != null) {
                typingAnim.cancel();
                typingAnim = null;
            }
            label.setAlpha(1f);
            label.setText(modelName.isEmpty() ? com.banshpallabs.ekant.Brand.NAME : modelName);
            orb.setBusy(false);
        }

        void setModelName(String name) {
            modelName = name == null ? "" : name;
            if (typingAnim == null) label.setText(modelName.isEmpty() ? com.banshpallabs.ekant.Brand.NAME : modelName);
        }

        /** Marks thumbs state: 1 = up, -1 = down/reported, 0 = none. */
        void setFeedback(int f) {
            upBtn.setImageTintList(android.content.res.ColorStateList.valueOf(f == 1 ? Ui.ACCENT2 : Ui.DIM));
            downBtn.setImageTintList(android.content.res.ColorStateList.valueOf(f == -1 ? Ui.BAD : Ui.DIM));
        }

        /** Hides a reported reply behind a notice. */
        void setHidden(boolean hidden, Runnable onShow) {
            if (!hidden) {
                body.setVisibility(View.VISIBLE);
                return;
            }
            body.setVisibility(View.GONE);
            error.setText("You reported this response, so it is hidden. Tap to show it.");
            error.setTextColor(Ui.DIM);
            error.setVisibility(View.VISIBLE);
            error.setOnClickListener(v -> {
                body.setVisibility(View.VISIBLE);
                error.setVisibility(View.GONE);
                if (onShow != null) onShow.run();
            });
        }

        void showError(String msg) {
            stopBusy();
            stageRow.setVisibility(View.GONE);
            error.setText("⚠  " + msg);
            error.setVisibility(View.VISIBLE);
            actions.setVisibility(View.VISIBLE);
            copyBtn.setVisibility(content.length() > 0 ? View.VISIBLE : View.GONE);
        }

        String text() {
            synchronized (this) {
                return content.toString();
            }
        }
    }
}
