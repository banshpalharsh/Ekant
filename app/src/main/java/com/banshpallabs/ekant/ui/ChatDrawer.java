package com.banshpallabs.ekant.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Dialog;
import android.content.Intent;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;

import com.banshpallabs.ekant.MainActivity;
import com.banshpallabs.ekant.R;
import com.banshpallabs.ekant.core.MemoryPlanner;
import com.banshpallabs.ekant.core.chat.ChatStore;
import com.banshpallabs.ekant.core.chat.Conversation;

/** Slide-in panel with chat history (grouped by date), search and app navigation. */
public final class ChatDrawer {
    private final MainActivity a;
    private final View scrim;
    private final LinearLayout panel;
    private final LinearLayout listBox;
    private final EditText search;
    private final TextView footerNote;
    private boolean open;
    private final int width;

    public ChatDrawer(MainActivity a, FrameLayout host) {
        this.a = a;
        width = Math.min(Ui.dp(a, 320), (int) (a.getResources().getDisplayMetrics().widthPixels * 0.86));

        scrim = new View(a);
        scrim.setBackgroundColor(0x88000000);
        scrim.setAlpha(0f);
        scrim.setVisibility(View.GONE);
        scrim.setOnClickListener(v -> close());
        host.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        panel = Ui.vbox(a);
        android.graphics.drawable.GradientDrawable pbg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{GlowBackground.withAlpha(Ui.ACCENT, Ui.dark ? 0x26 : 0x14) | 0, Ui.DRAWER, Ui.DRAWER});
        panel.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                new android.graphics.drawable.ColorDrawable(Ui.DRAWER), pbg}));
        panel.setElevation(Ui.dp(a, 8));
        panel.setClickable(true);
        panel.setVisibility(View.GONE);
        panel.setTranslationX(-width);
        host.addView(panel, new FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));

        LinearLayout head = Ui.hbox(a);
        head.setPadding(Ui.dp(a, 18), Ui.dp(a, 16), Ui.dp(a, 8), Ui.dp(a, 12));
        OrbView logo = new OrbView(a, false);
        head.addView(logo, new LinearLayout.LayoutParams(Ui.dp(a, 34), Ui.dp(a, 34)));
        LinearLayout names = Ui.vbox(a);
        names.setPadding(Ui.dp(a, 12), 0, 0, 0);
        names.addView(Ui.text(a, com.banshpallabs.ekant.Brand.NAME, 19, Ui.TEXT, true));
        names.addView(Ui.text(a, "Private AI · on this phone", 12, Ui.DIM, false));
        head.addView(names, Ui.weight(1));
        panel.addView(head);

        LinearLayout newChat = Ui.hbox(a);
        newChat.setGravity(android.view.Gravity.CENTER);
        newChat.setBackground(Ui.gradientRipple(a, 16));
        newChat.setPadding(0, Ui.dp(a, 12), 0, Ui.dp(a, 12));
        newChat.addView(Ui.icon(a, R.drawable.ic_new_chat, Ui.ON_ACCENT, 18));
        newChat.addView(Ui.text(a, "  New chat", 15, Ui.ON_ACCENT, true));
        LinearLayout.LayoutParams nl = Ui.matchWrap();
        nl.leftMargin = Ui.dp(a, 14);
        nl.rightMargin = Ui.dp(a, 14);
        nl.bottomMargin = Ui.dp(a, 8);
        newChat.setOnClickListener(v -> {
            close();
            a.newChatByUser();
        });
        panel.addView(newChat, nl);

        search = Ui.input(a, "Search chats", false);
        search.setTextSize(14);
        search.setCompoundDrawablePadding(Ui.dp(a, 8));
        android.graphics.drawable.Drawable sd = a.getDrawable(R.drawable.ic_search);
        if (sd != null) {
            sd = sd.mutate();
            sd.setTint(Ui.DIM);
            sd.setBounds(0, 0, Ui.dp(a, 18), Ui.dp(a, 18));
            search.setCompoundDrawables(sd, null, null, null);
        }
        search.setBackground(Ui.round(a, Ui.SURFACE2, 12, 0));
        LinearLayout.LayoutParams slp = Ui.matchWrap();
        slp.leftMargin = Ui.dp(a, 12);
        slp.rightMargin = Ui.dp(a, 12);
        slp.topMargin = Ui.dp(a, 4);
        slp.bottomMargin = Ui.dp(a, 6);
        panel.addView(search, slp);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int af) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) {}
            public void afterTextChanged(Editable e) { refresh(); }
        });

        ScrollView sv = new ScrollView(a);
        sv.setVerticalScrollBarEnabled(false);
        listBox = Ui.vbox(a);
        listBox.setPadding(Ui.dp(a, 8), 0, Ui.dp(a, 8), Ui.dp(a, 8));
        sv.addView(listBox);
        panel.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        panel.addView(Ui.divider(a));
        LinearLayout models = navRow(R.drawable.ic_models, "Models");
        models.setOnClickListener(v -> {
            close();
            a.showModels();
        });
        panel.addView(models);
        LinearLayout settings = navRow(R.drawable.ic_settings, "Settings");
        settings.setOnClickListener(v -> {
            close();
            a.showSettings();
        });
        panel.addView(settings);
        LinearLayout guide = navRow(R.drawable.ic_guide, "Guide · which model reads what");
        guide.setOnClickListener(v -> {
            close();
            a.showGuide();
        });
        panel.addView(guide);
        footerNote = Ui.text(a, "", 11, Ui.DIM, false);
        footerNote.setPadding(Ui.dp(a, 20), Ui.dp(a, 2), Ui.dp(a, 16), Ui.dp(a, 12));
        panel.addView(footerNote);
    }

    private LinearLayout navRow(int icon, String label) {
        LinearLayout r = Ui.hbox(a);
        r.setPadding(Ui.dp(a, 18), Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12));
        r.setBackground(Ui.rowRipple(a, 12));
        r.addView(Ui.icon(a, icon, Ui.TEXT, 20));
        TextView t = Ui.text(a, label, 15, Ui.TEXT, true);
        t.setPadding(Ui.dp(a, 14), 0, 0, 0);
        r.addView(t, Ui.weight(1));
        LinearLayout.LayoutParams lp = Ui.matchWrap();
        lp.leftMargin = Ui.dp(a, 6);
        lp.rightMargin = Ui.dp(a, 6);
        r.setLayoutParams(lp);
        return r;
    }

    public boolean isOpen() {
        return open;
    }

    public void open() {
        if (open) return;
        open = true;
        a.updateBack();
        refresh();
        android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                a.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(panel.getWindowToken(), 0);
        scrim.setVisibility(View.VISIBLE);
        panel.setVisibility(View.VISIBLE);
        scrim.animate().alpha(1f).setDuration(200).setListener(null).start();
        panel.animate().translationX(0).setDuration(220).setListener(null).start();
    }

    public void close() {
        if (!open) return;
        open = false;
        a.updateBack();
        scrim.animate().alpha(0f).setDuration(180).setListener(null).start();
        panel.animate().translationX(-width).setDuration(200).setListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (!open) {
                    panel.setVisibility(View.GONE);
                    scrim.setVisibility(View.GONE);
                }
            }
        }).start();
    }

    /** Reloads the chat list (off the main thread) and redraws it. */
    public void refresh() {
        final String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        a.bg().execute(() -> {
            List<ChatStore.Summary> all = a.chats().list();
            long size = a.chats().sizeOnDisk();
            a.ui(() -> draw(all, q, size));
        });
    }

    private void draw(List<ChatStore.Summary> all, String q, long size) {
        listBox.removeAllViews();
        Conversation cur = a.chatScreen().conversation();
        String currentId = cur == null ? null : cur.id;
        String lastGroup = null;
        int shown = 0;
        for (ChatStore.Summary s : all) {
            if (!q.isEmpty() && !s.searchText.contains(q)) continue;
            String g = s.pinned ? "Pinned" : group(s.updated);
            if (!g.equals(lastGroup)) {
                TextView h = Ui.text(a, g, 12, Ui.DIM, true);
                h.setPadding(Ui.dp(a, 12), Ui.dp(a, shown == 0 ? 8 : 16), 0, Ui.dp(a, 4));
                listBox.addView(h);
                lastGroup = g;
            }
            listBox.addView(row(s, s.id.equals(currentId)));
            shown++;
        }
        if (shown == 0) {
            TextView t = Ui.text(a, q.isEmpty() ? "Your chats will appear here. They are saved only on this phone." : "No chats match \"" + q + "\"", 13, Ui.DIM, false);
            t.setPadding(Ui.dp(a, 12), Ui.dp(a, 16), Ui.dp(a, 12), 0);
            listBox.addView(t);
        }
        footerNote.setText(all.size() + (all.size() == 1 ? " chat" : " chats") + " · " + MemoryPlanner.human(size) + " on this phone");
    }

    private View row(ChatStore.Summary s, boolean current) {
        LinearLayout r = Ui.hbox(a);
        r.setPadding(Ui.dp(a, 12), Ui.dp(a, 10), Ui.dp(a, 4), Ui.dp(a, 10));
        r.setBackground(current ? Ui.ripple(a, GlowBackground.withAlpha(Ui.ACCENT, 0x2E), 12, 0) : Ui.rowRipple(a, 12));
        TextView t = Ui.oneLine(Ui.text(a, s.title, 14.5f, Ui.TEXT, current));
        r.addView(t, Ui.weight(1));
        ImageView more = MessageViews.Assistant.smallIcon(a, R.drawable.ic_more, "Chat options");
        more.setOnClickListener(v -> actions(s));
        r.addView(more);
        r.setOnClickListener(v -> {
            close();
            a.chatScreen().openChat(s.id);
        });
        r.setOnLongClickListener(v -> {
            actions(s);
            return true;
        });
        return r;
    }

    private void actions(ChatStore.Summary s) {
        LinearLayout v = Ui.vbox(a);
        Dialog[] d = new Dialog[1];
        TextView title = Ui.sheetTitle(a, s.title);
        Ui.oneLine(title);
        v.addView(title);
        LinearLayout rename = Ui.sheetRow(a, R.drawable.ic_edit, "Rename", null, true, null);
        rename.setOnClickListener(x -> {
            d[0].dismiss();
            rename(s);
        });
        v.addView(rename);
        LinearLayout pin = Ui.sheetRow(a, R.drawable.ic_pin, s.pinned ? "Unpin" : "Pin to top", null, true, null);
        pin.setOnClickListener(x -> {
            d[0].dismiss();
            a.bg().execute(() -> {
                try {
                    Conversation c = a.chats().load(s.id);
                    c.pinned = !c.pinned;
                    a.chats().saveMeta(c);
                } catch (Exception ignored) {
                }
                a.ui(this::refresh);
            });
        });
        v.addView(pin);
        LinearLayout share = Ui.sheetRow(a, R.drawable.ic_share, "Share as text", "Markdown, without attachment contents", true, null);
        share.setOnClickListener(x -> {
            d[0].dismiss();
            a.bg().execute(() -> {
                try {
                    Conversation c = a.chats().load(s.id);
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("text/plain");
                    i.putExtra(Intent.EXTRA_SUBJECT, c.title);
                    i.putExtra(Intent.EXTRA_TEXT, c.toMarkdown());
                    a.ui(() -> a.startActivity(Intent.createChooser(i, "Share chat")));
                } catch (Exception e) {
                    a.ui(() -> Ui.toast(a, "Could not share: " + e.getMessage()));
                }
            });
        });
        v.addView(share);
        LinearLayout del = Ui.sheetRow(a, R.drawable.ic_trash, "Delete", "Removes the chat and its files from this phone", true, null);
        ((TextView) ((LinearLayout) del.getChildAt(1)).getChildAt(0)).setTextColor(Ui.BAD);
        ((ImageView) del.getChildAt(0)).setImageTintList(android.content.res.ColorStateList.valueOf(Ui.BAD));
        del.setOnClickListener(x -> {
            d[0].dismiss();
            Ui.dialog(a).setTitle("Delete chat?")
                    .setMessage("\"" + s.title + "\" and its attachments will be deleted from this phone.")
                    .setPositiveButton("Delete", (dd, w) -> a.bg().execute(() -> {
                        a.chats().delete(s.id);
                        a.ui(() -> {
                            a.chatScreen().onChatDeleted(s.id);
                            refresh();
                        });
                    }))
                    .setNegativeButton("Cancel", null).show();
        });
        v.addView(del);
        d[0] = Ui.sheet(a, v);
    }

    private void rename(ChatStore.Summary s) {
        EditText et = Ui.input(a, "Chat name", false);
        et.setText(s.title);
        et.setSelectAllOnFocus(true);
        LinearLayout box = Ui.vbox(a);
        box.setPadding(Ui.dp(a, 22), Ui.dp(a, 8), Ui.dp(a, 22), 0);
        box.addView(et);
        Ui.dialog(a).setTitle("Rename chat").setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String t = et.getText().toString();
                    a.bg().execute(() -> {
                        try {
                            a.chats().rename(s.id, t);
                        } catch (Exception ignored) {
                        }
                        a.ui(() -> {
                            Conversation cur = a.chatScreen().conversation();
                            if (cur != null && cur.id.equals(s.id)) cur.title = t.trim();
                            refresh();
                        });
                    });
                })
                .setNegativeButton("Cancel", null).show();
    }

    static String group(long ts) {
        Calendar now = Calendar.getInstance();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ts);
        long startToday = startOfDay(now);
        if (ts >= startToday) return "Today";
        if (ts >= startToday - 86_400_000L) return "Yesterday";
        if (ts >= startToday - 7 * 86_400_000L) return "Previous 7 days";
        if (ts >= startToday - 30 * 86_400_000L) return "Previous 30 days";
        if (c.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
            return c.getDisplayName(Calendar.MONTH, Calendar.LONG, Locale.getDefault());
        }
        return String.valueOf(c.get(Calendar.YEAR));
    }

    private static long startOfDay(Calendar now) {
        Calendar c = (Calendar) now.clone();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }
}
