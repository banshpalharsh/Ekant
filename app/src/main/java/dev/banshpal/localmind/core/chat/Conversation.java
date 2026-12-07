package dev.banshpal.localmind.core.chat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** One chat: metadata + messages. Persisted as chats/&lt;id&gt;/chat.json by ChatStore. */
public final class Conversation {
    public static final class Message {
        public String role;          // "user" | "assistant"
        public String content = "";
        public String reasoning = "";
        public String stats = "";
        public String error = "";
        public String model = "";
        public long ts = System.currentTimeMillis();
        public long thinkMs;
        /** 1 = liked, -1 = disliked, -2 = reported (hidden). */
        public int feedback;
        public final List<Attachment> attachments = new ArrayList<>();

        public Message(String role, String content) {
            this.role = role;
            this.content = content == null ? "" : content;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject().put("role", role).put("content", content).put("ts", ts);
            if (!reasoning.isEmpty()) o.put("reasoning", reasoning);
            if (!stats.isEmpty()) o.put("stats", stats);
            if (!error.isEmpty()) o.put("error", error);
            if (!model.isEmpty()) o.put("model", model);
            if (thinkMs > 0) o.put("thinkMs", thinkMs);
            if (feedback != 0) o.put("feedback", feedback);
            if (!attachments.isEmpty()) {
                JSONArray a = new JSONArray();
                for (Attachment x : attachments) a.put(x.toJson());
                o.put("attachments", a);
            }
            return o;
        }

        static Message fromJson(JSONObject o) {
            Message m = new Message(o.optString("role", "user"), o.optString("content", ""));
            m.reasoning = o.optString("reasoning", "");
            m.stats = o.optString("stats", "");
            m.error = o.optString("error", "");
            m.model = o.optString("model", "");
            m.ts = o.optLong("ts", System.currentTimeMillis());
            m.thinkMs = o.optLong("thinkMs");
            m.feedback = o.optInt("feedback");
            JSONArray a = o.optJSONArray("attachments");
            if (a != null) for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i);
                if (x != null) m.attachments.add(Attachment.fromJson(x));
            }
            return m;
        }
    }

    public String id;
    public String title = "New chat";
    public long created = System.currentTimeMillis();
    public long updated = created;
    public String preset = "";
    public String model = "";
    public boolean pinned;
    public final List<Message> messages = new ArrayList<>();

    /** Title from the first user message (or its first attachment). */
    public void autoTitle() {
        if (!"New chat".equals(title)) return;
        for (Message m : messages) {
            if (!"user".equals(m.role)) continue;
            String t = m.content.trim().replaceAll("\\s+", " ");
            if (t.isEmpty() && !m.attachments.isEmpty()) t = m.attachments.get(0).name;
            if (t.isEmpty()) return;
            title = t.length() > 48 ? t.substring(0, 47).trim() + "…" : t;
            return;
        }
    }

    public String preview() {
        for (int i = messages.size() - 1; i >= 0; i--) {
            String c = messages.get(i).content.trim().replaceAll("\\s+", " ");
            if (!c.isEmpty()) return c.length() > 80 ? c.substring(0, 79) + "…" : c;
        }
        return "";
    }

    public JSONObject toJson() throws JSONException {
        JSONObject o = new JSONObject().put("id", id).put("title", title).put("created", created)
                .put("updated", updated).put("preset", preset).put("model", model).put("pinned", pinned).put("version", 1);
        JSONArray a = new JSONArray();
        for (Message m : messages) a.put(m.toJson());
        o.put("messages", a);
        return o;
    }

    public static Conversation fromJson(JSONObject o) {
        Conversation c = new Conversation();
        c.id = o.optString("id");
        c.title = o.optString("title", "New chat");
        c.created = o.optLong("created");
        c.updated = o.optLong("updated", c.created);
        c.preset = o.optString("preset", "");
        c.model = o.optString("model", "");
        c.pinned = o.optBoolean("pinned");
        JSONArray a = o.optJSONArray("messages");
        if (a != null) for (int i = 0; i < a.length(); i++) {
            JSONObject m = a.optJSONObject(i);
            if (m != null) c.messages.add(Message.fromJson(m));
        }
        return c;
    }

    /** Markdown export for sharing. */
    public String toMarkdown() {
        StringBuilder sb = new StringBuilder("# ").append(title).append("\n\n");
        for (Message m : messages) {
            sb.append("user".equals(m.role) ? "**You:**\n" : "**Ekant" + (m.model.isEmpty() ? "" : " (" + m.model + ")") + ":**\n");
            for (Attachment at : m.attachments) sb.append("> ").append(at.icon()).append(' ').append(at.name).append('\n');
            sb.append(m.content.isEmpty() && !m.error.isEmpty() ? "_" + m.error + "_" : m.content).append("\n\n");
        }
        return sb.toString().trim() + "\n";
    }
}
