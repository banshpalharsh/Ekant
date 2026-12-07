package com.banshpallabs.ekant;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;

import com.banshpallabs.ekant.core.Preset;

/** Settings, persisted in SharedPreferences. */
public final class Prefs {
    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        sp = ctx.getSharedPreferences("ekant", Context.MODE_PRIVATE);
    }

    public Preset preset() { return Preset.byId(sp.getString("preset", Preset.QUICK.id)); }
    public void preset(Preset p) { sp.edit().putString("preset", p.id).apply(); }

    public String systemPrompt(Preset p) { return sp.getString("sys_" + p.id, p.defaultSystemPrompt); }

    /** What the model actually receives: always-on safety rules + the editable instructions. */
    public String effectiveSystemPrompt(Preset p) {
        String custom = systemPrompt(p).trim();
        return Brand.SAFETY_RULES + (custom.isEmpty() ? "" : "\n\n" + custom);
    }

    /** Accent color family index (see Ui.ACCENT_NAMES). */
    /** How many times the app was started (ads skip the very first start). */
    public int launches() { return sp.getInt("launches", 0); }
    public void launches(int n) { sp.edit().putInt("launches", n).apply(); }
    /** Wall-clock time until which no ads are shown (rewarded video in Settings). */
    public long adFreeUntil() { return sp.getLong("adFreeUntil", 0); }
    public void adFreeUntil(long t) { sp.edit().putLong("adFreeUntil", t).apply(); }

    public int accent() { return sp.getInt("accent", com.banshpallabs.ekant.ui.Ui.DEFAULT_ACCENT); }
    public void accent(int a) { sp.edit().putInt("accent", a).apply(); }
    public void systemPrompt(Preset p, String s) { sp.edit().putString("sys_" + p.id, s).apply(); }

    /** 0 = auto (performance cores only). */
    public int threads() { return sp.getInt("threads", 0); }
    public void threads(int t) { sp.edit().putInt("threads", t).apply(); }

    /** 0 = auto (largest context that fits RAM, capped by preset). */
    public int ctxOverride() { return sp.getInt("ctx", 0); }
    public void ctxOverride(int c) { sp.edit().putInt("ctx", c).apply(); }

    /** q8_0 KV cache + flash attention: half the KV memory, allows ~2x context. */
    public boolean kvQuant() { return sp.getBoolean("kvq", true); }
    public void kvQuant(boolean b) { sp.edit().putBoolean("kvq", b).apply(); }

    /** Save the processed system prompt to disk so the next session skips prefill. */
    public boolean snapshots() { return sp.getBoolean("snap", true); }
    public void snapshots(boolean b) { sp.edit().putBoolean("snap", b).apply(); }

    /** Turn off "thinking" in Qwen3-style models unless the Reasoning preset is selected. */
    public boolean smartThinking() { return sp.getBoolean("think_auto", true); }
    public void smartThinking(boolean b) { sp.edit().putBoolean("think_auto", b).apply(); }

    public boolean lanServer() { return sp.getBoolean("lan", false); }
    public void lanServer(boolean b) { sp.edit().putBoolean("lan", b).apply(); }

    public String apiKey() {
        String k = sp.getString("api_key", null);
        if (k == null) {
            byte[] b = new byte[18];
            new SecureRandom().nextBytes(b);
            StringBuilder sb = new StringBuilder("lm-");
            for (byte x : b) sb.append(String.format("%02x", x));
            k = sb.toString();
            sp.edit().putString("api_key", k).apply();
        }
        return k;
    }

    /** Load the image/audio adapter with the model when one is paired. Costs RAM. */
    public boolean loadAdapters() { return sp.getBoolean("adapters", true); }
    public void loadAdapters(boolean b) { sp.edit().putBoolean("adapters", b).apply(); }

    /** 0 = follow system, 1 = dark, 2 = light. */
    public int theme() { return sp.getInt("theme", 1); }
    public void theme(int t) { sp.edit().putInt("theme", t).apply(); }

    public String lastChat() { return sp.getString("last_chat", null); }
    public void lastChat(String id) { sp.edit().putString("last_chat", id).apply(); }

    public String hfToken() { return sp.getString("hf_token", ""); }
    public void hfToken(String t) { sp.edit().putString("hf_token", t == null ? "" : t.trim()).apply(); }

    public String lastModel() { return sp.getString("last_model", null); }
    public void lastModel(String path) { sp.edit().putString("last_model", path).apply(); }

    public boolean autoLoad() { return sp.getBoolean("autoload", true); }
    public void autoLoad(boolean b) { sp.edit().putBoolean("autoload", b).apply(); }

    public int enginePid() { return sp.getInt("engine_pid", -1); }
    public void enginePid(int pid) { sp.edit().putInt("engine_pid", pid).apply(); }

    public long downloadId(String fileName) { return sp.getLong("dl_" + fileName, -1); }
    public void downloadId(String fileName, long id) {
        if (id < 0) sp.edit().remove("dl_" + fileName).apply();
        else sp.edit().putLong("dl_" + fileName, id).apply();
    }

    public java.util.Map<String, ?> all() { return sp.getAll(); }
}
