package dev.banshpal.localmind.core.chat;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;

import dev.banshpal.localmind.core.LlamaClient;
import dev.banshpal.localmind.core.MemoryPlanner;
import dev.banshpal.localmind.core.files.Chunker;

/**
 * Turns a conversation into an engine request and runs it.
 *
 * Context budget problem: a phone model may have 2-8K tokens of context while a PDF can be 50K.
 * When the newest message does not fit, the caller can choose:
 *   PARTS      - read the document chunk by chunk, keep short notes per chunk (map), then answer
 *                from the notes (reduce). The notes are saved, so later turns stay small.
 *   FIRST_PART - keep only the beginning of the document.
 */
public final class ChatSession {
    public static final int IMAGE_TOKENS = 600;

    public enum LongMode { FULL, PARTS, FIRST_PART }

    public static final class Options {
        public String systemPrompt = "";
        public int ctx = 4096;
        public int maxTokens = 512;
        public double temperature = 0.7, topP = 0.95, minP = 0.05, repeatPenalty = 1.05;
        public int topK = 40;
        /** null = leave the template default. */
        public Boolean enableThinking;
        public boolean vision;
        public boolean audio;
    }

    public static final class Plan {
        public int budget;
        public int needed;
        public boolean fits;
        public int parts;
        public Attachment biggest;
    }

    public interface Listener extends LlamaClient.StreamListener {
        /** "Reading part 2 of 5…" while documents are processed in parts. */
        void onStage(String text, int step, int steps);
    }

    private final ChatStore store;
    private final LlamaClient client;
    private volatile boolean cancelled;

    public ChatSession(ChatStore store, LlamaClient client) {
        this.store = store;
        this.client = client;
    }

    public void cancel() {
        cancelled = true;
        client.cancel();
    }

    // ---- budgeting ---------------------------------------------------------------------------

    public static int budget(Options o) {
        return Math.max(256, o.ctx - o.maxTokens - 64);
    }

    public static int tokens(Conversation.Message m, Options o) {
        int t = MemoryPlanner.estimateTokens(m.content) + 8;
        for (Attachment a : m.attachments) {
            switch (a.kind) {
                case IMAGE: t += o.vision ? IMAGE_TOKENS : 16; break;
                case AUDIO: t += o.audio ? audioTokens(a) : 16; break;
                default: t += a.digestFile != null ? digestTokens(a) : a.tokens + 24;
            }
        }
        return t;
    }

    private static int digestTokens(Attachment a) {
        // digest size is stored in note as part of the run; fall back to a modest estimate
        return Math.max(200, Math.min(a.tokens, 1500));
    }

    static int audioTokens(Attachment a) {
        // ~16 KB/s for typical mp3/wav at 16 kHz, ~13 tokens per second of audio
        long seconds = Math.max(1, a.bytes / ("wav".equals(a.audioFormat) ? 32000 : 16000));
        return (int) Math.min(6000, seconds * 13 + 32);
    }

    public Plan plan(Conversation c, Options o) {
        Plan p = new Plan();
        p.budget = budget(o);
        Conversation.Message last = c.messages.get(c.messages.size() - 1);
        p.needed = MemoryPlanner.estimateTokens(o.systemPrompt) + tokens(last, o);
        p.fits = p.needed <= p.budget;
        int maxTok = 0;
        for (Attachment a : last.attachments) {
            if (a.kind == Attachment.Kind.TEXT && a.digestFile == null && a.tokens > maxTok) {
                maxTok = a.tokens;
                p.biggest = a;
            }
        }
        if (p.biggest != null) p.parts = Math.max(1, (int) Math.ceil(p.biggest.tokens / (double) chunkBudget(o, last)));
        return p;
    }

    private static int chunkBudget(Options o, Conversation.Message last) {
        return Math.max(400, o.ctx - 260 /*notes*/ - 220 /*instructions*/ - MemoryPlanner.estimateTokens(last.content) - 64);
    }

    // ---- prompt building ---------------------------------------------------------------------

    /** Builds the OpenAI-style messages array, dropping the oldest turns that do not fit. */
    public JSONArray buildMessages(Conversation c, Options o) throws IOException, JSONException {
        int budget = budget(o) - MemoryPlanner.estimateTokens(o.systemPrompt);
        List<JSONObject> picked = new ArrayList<>();
        int used = 0;
        int first = c.messages.size();
        for (int i = c.messages.size() - 1; i >= 0; i--) {
            Conversation.Message m = c.messages.get(i);
            if ("assistant".equals(m.role) && m.content.isEmpty()) continue; // failed / cancelled replies
            int t = tokens(m, o);
            if (used + t > budget && !picked.isEmpty()) break;
            used += t;
            picked.add(0, messageJson(c, m, o));
            first = i;
        }
        while (!picked.isEmpty() && "assistant".equals(picked.get(0).optString("role"))) picked.remove(0);
        JSONArray out = new JSONArray();
        if (!o.systemPrompt.isEmpty()) out.put(new JSONObject().put("role", "system").put("content", o.systemPrompt));
        for (JSONObject j : picked) out.put(j);
        lastTrimmed = first > 0;
        return out;
    }

    /** True when the last buildMessages() call left older messages out. */
    public boolean lastTrimmed;

    private JSONObject messageJson(Conversation c, Conversation.Message m, Options o) throws IOException, JSONException {
        JSONObject j = new JSONObject().put("role", m.role);
        if (!"user".equals(m.role) || m.attachments.isEmpty()) return j.put("content", m.content);
        StringBuilder text = new StringBuilder();
        JSONArray media = new JSONArray();
        for (Attachment a : m.attachments) {
            switch (a.kind) {
                case TEXT: {
                    String body;
                    String head = "<file name=\"" + a.name.replace("\"", "'") + "\""
                            + (a.docKind.isEmpty() ? "" : " type=\"" + a.docKind + "\"")
                            + (a.pages > 0 ? " pages=\"" + a.pages + "\"" : "");
                    if (a.digestFile != null) {
                        body = store.readText(c, a.digestFile);
                        head += " note=\"" + a.note + "\"";
                    } else {
                        body = a.pendingText != null ? a.pendingText : store.readText(c, a.file);
                    }
                    text.append(head).append(">\n").append(body.trim()).append("\n</file>\n\n");
                    break;
                }
                case IMAGE:
                    if (o.vision) {
                        byte[] b = a.pendingBytes != null ? a.pendingBytes : store.readBytes(c, a.file);
                        media.put(new JSONObject().put("type", "image_url").put("image_url",
                                new JSONObject().put("url", "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(b))));
                    } else {
                        text.append("[Image \"").append(a.name).append("\" was attached, but the current model cannot see images.]\n\n");
                    }
                    break;
                case AUDIO:
                    if (o.audio) {
                        byte[] b = a.pendingBytes != null ? a.pendingBytes : store.readBytes(c, a.file);
                        media.put(new JSONObject().put("type", "input_audio").put("input_audio",
                                new JSONObject().put("data", Base64.getEncoder().encodeToString(b)).put("format", a.audioFormat)));
                    } else {
                        text.append("[Audio \"").append(a.name).append("\" was attached, but the current model cannot hear audio.]\n\n");
                    }
                    break;
            }
        }
        String content = text.append(m.content).toString().trim();
        if (media.length() == 0) return j.put("content", content);
        JSONArray parts = new JSONArray();
        for (int i = 0; i < media.length(); i++) parts.put(media.get(i));
        parts.put(new JSONObject().put("type", "text").put("text", content.isEmpty() ? "Describe this." : content));
        return j.put("content", parts);
    }

    private JSONObject body(JSONArray messages, Options o, int maxTokens, double temperature) throws JSONException {
        JSONObject b = new JSONObject()
                .put("messages", messages)
                .put("max_tokens", maxTokens)
                .put("temperature", temperature)
                .put("top_p", o.topP)
                .put("top_k", o.topK)
                .put("min_p", o.minP)
                .put("repeat_penalty", o.repeatPenalty);
        if (o.enableThinking != null) b.put("chat_template_kwargs", new JSONObject().put("enable_thinking", o.enableThinking));
        return b;
    }

    // ---- running -----------------------------------------------------------------------------

    /** Runs the request for the last (user) message. Blocks; call off the main thread. */
    public LlamaClient.Result run(Conversation c, Options o, LongMode mode, Listener l) throws IOException, JSONException {
        cancelled = false;
        store.save(c); // payloads must be on disk before digests are written next to them
        Conversation.Message last = c.messages.get(c.messages.size() - 1);
        if (mode != LongMode.FULL) {
            for (Attachment a : last.attachments) {
                if (a.kind != Attachment.Kind.TEXT || a.digestFile != null) continue;
                if (mode == LongMode.PARTS && a.tokens <= 400) continue; // small files go in whole
                if (mode == LongMode.FIRST_PART) firstPart(c, a, o, last);
                else readInParts(c, a, o, last, l);
                if (cancelled) {
                    LlamaClient.Result r = new LlamaClient.Result();
                    r.cancelled = true;
                    return r;
                }
            }
            store.save(c);
        }
        JSONArray messages = buildMessages(c, o);
        if (l != null) l.onStage("", 0, 0);
        return client.chat(body(messages, o, o.maxTokens, o.temperature), l);
    }

    private void firstPart(Conversation c, Attachment a, Options o, Conversation.Message last) throws IOException {
        int room = budget(o) - MemoryPlanner.estimateTokens(o.systemPrompt) - MemoryPlanner.estimateTokens(last.content) - 80;
        String full = store.readText(c, a.file);
        List<String> chunks = Chunker.split(full, Math.max(200, room));
        String first = chunks.isEmpty() ? "" : chunks.get(0);
        String name = "digest_" + a.file.replace('.', '_') + ".txt";
        store.writeFile(c, name, first.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        a.digestFile = name;
        a.note = "first " + Math.round(100.0 * first.length() / Math.max(1, full.length())) + "% only";
    }

    private void readInParts(Conversation c, Attachment a, Options o, Conversation.Message last, Listener l)
            throws IOException, JSONException {
        String task = last.content.trim().isEmpty() ? "Summarize this document." : last.content.trim();
        String text = store.readText(c, a.file);
        int level = 0;
        int totalParts = 0;
        while (true) {
            List<String> chunks = Chunker.split(text, chunkBudget(o, last));
            totalParts += chunks.size();
            StringBuilder notes = new StringBuilder();
            for (int i = 0; i < chunks.size(); i++) {
                if (cancelled) return;
                if (l != null) l.onStage("Reading " + a.name + (level > 0 ? " (combining notes)" : "") + " — part " + (i + 1) + " of " + chunks.size(), i + 1, chunks.size());
                JSONArray msgs = new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content",
                                "You read one part of a long document and write compact notes. Keep numbers, names, dates and facts exactly. No introductions."))
                        .put(new JSONObject().put("role", "user").put("content",
                                "Task: " + task + "\n\n<part n=\"" + (i + 1) + "\" of=\"" + chunks.size() + "\" file=\"" + a.name + "\">\n"
                                        + chunks.get(i) + "\n</part>\n\nWrite brief notes (max 120 words) with everything in this part that helps with the task."
                                        + " If nothing is relevant, write: nothing relevant."));
                Options partOpts = o;
                LlamaClient.Result r = client.chat(body(msgs, partOpts, 220, 0.2), null);
                if (r.cancelled || cancelled) return;
                String n = r.content.toString().trim();
                if (!n.isEmpty() && !n.toLowerCase(Locale.US).startsWith("nothing relevant")) {
                    notes.append("[Part ").append(i + 1).append("] ").append(n).append("\n\n");
                }
            }
            text = notes.length() == 0 ? "(The document contained nothing relevant to the task.)" : notes.toString().trim();
            int room = budget(o) - MemoryPlanner.estimateTokens(o.systemPrompt) - MemoryPlanner.estimateTokens(last.content) - 80;
            if (MemoryPlanner.estimateTokens(text) <= room || ++level >= 3) break;
        }
        String name = "digest_" + a.file.replace('.', '_') + ".txt";
        store.writeFile(c, name, text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        a.digestFile = name;
        a.note = "read in " + totalParts + " parts";
    }
}
