package dev.banshpal.localmind.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import dev.banshpal.localmind.core.chat.Attachment;
import dev.banshpal.localmind.core.chat.ChatSession;
import dev.banshpal.localmind.core.chat.ChatStore;
import dev.banshpal.localmind.core.chat.Conversation;

/** Chat storage + prompt pipeline against a real llama-server (tiny random model, ctx 2048). */
public class ChatTest {
    static int fail = 0, pass = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (ok) pass++; else fail++;
    }

    static Attachment textAtt(String name, String text) {
        Attachment a = new Attachment();
        a.kind = Attachment.Kind.TEXT;
        a.name = name;
        a.docKind = "Text";
        a.pendingText = text;
        a.tokens = MemoryPlanner.estimateTokens(text);
        return a;
    }

    public static void main(String[] args) throws Exception {
        int port = Integer.parseInt(args[0]);
        File root = new File(args[1]);
        ChatStore store = new ChatStore(root);
        store.deleteAll();
        LlamaClient client = new LlamaClient("127.0.0.1", port, null);
        ChatSession.Options o = new ChatSession.Options();
        o.ctx = 2048;
        o.maxTokens = 64;
        o.systemPrompt = "You are a helpful assistant.";
        o.enableThinking = false;

        // 1. small attachment, normal run, persistence
        Conversation c = store.create();
        Conversation.Message u = new Conversation.Message("user", "What does the note say?");
        u.attachments.add(textAtt("note.txt", "The meeting moved to Friday at 10:00."));
        c.messages.add(u);
        ChatSession s = new ChatSession(store, client);
        ChatSession.Plan plan = s.plan(c, o);
        check(plan.fits, "small attachment fits (" + plan.needed + "/" + plan.budget + ")");
        JSONArray built = s.buildMessages(c, o);
        String userContent = built.getJSONObject(1).getString("content");
        check(userContent.contains("<file name=\"note.txt\"") && userContent.contains("moved to Friday") && userContent.endsWith("What does the note say?"),
                "attachment wrapped in <file> block before the question");
        LlamaClient.Result r = s.run(c, o, ChatSession.LongMode.FULL, null);
        check(r.timings != null && r.timings.predictedN > 0, "run FULL streamed " + (r.timings == null ? 0 : r.timings.predictedN) + " tokens");
        Conversation.Message a = new Conversation.Message("assistant", r.content.toString());
        c.messages.add(a);
        store.save(c);
        Conversation re = store.load(c.id);
        check(re.messages.size() == 2 && re.messages.get(0).attachments.get(0).file != null
                && store.readText(re, re.messages.get(0).attachments.get(0).file).contains("Friday"), "chat + attachment payload persisted and reloaded");
        check("What does the note say?".equals(re.title), "auto title = " + re.title);

        // 2. long document -> read in parts
        StringBuilder doc = new StringBuilder();
        for (int i = 0; i < 700; i++) doc.append("Section ").append(i).append(": the phone benchmark reached ").append(i % 37).append(" tokens per second on day ").append(i).append(".\n\n");
        Conversation c2 = store.create();
        Conversation.Message u2 = new Conversation.Message("user", "What was the best tokens per second?");
        u2.attachments.add(textAtt("bench.log", doc.toString()));
        c2.messages.add(u2);
        ChatSession s2 = new ChatSession(store, client);
        ChatSession.Plan p2 = s2.plan(c2, o);
        check(!p2.fits && p2.parts >= 3, "long doc does not fit: needs " + p2.needed + " of " + p2.budget + ", ~" + p2.parts + " parts");
        AtomicInteger stages = new AtomicInteger();
        ChatSession.Listener l = new ChatSession.Listener() {
            public void onStage(String text, int step, int steps) { if (steps > 0) stages.incrementAndGet(); }
            public void onPromptProgress(int p, int t, int cch) {}
            public void onReasoning(String d) {}
            public void onContent(String d) {}
        };
        long t0 = System.currentTimeMillis();
        LlamaClient.Result r2 = s2.run(c2, o, ChatSession.LongMode.PARTS, l);
        Attachment att2 = c2.messages.get(0).attachments.get(0);
        check(r2.timings != null && att2.digestFile != null && att2.note.startsWith("read in"),
                "PARTS: " + stages.get() + " part calls, note='" + att2.note + "', final answer " + (r2.timings == null ? 0 : r2.timings.predictedN) + " tokens, " + (System.currentTimeMillis() - t0) + " ms");
        check(s2.plan(c2, o).fits, "after digest the message fits the context");
        check(r2.timings.promptN + r2.timings.cacheN <= o.ctx, "final prompt within ctx (" + (r2.timings.promptN + r2.timings.cacheN) + ")");

        // 3. first part only
        Conversation c3 = store.create();
        Conversation.Message u3 = new Conversation.Message("user", "Summarize");
        u3.attachments.add(textAtt("bench2.log", doc.toString()));
        c3.messages.add(u3);
        LlamaClient.Result r3 = new ChatSession(store, client).run(c3, o, ChatSession.LongMode.FIRST_PART, null);
        Attachment att3 = c3.messages.get(0).attachments.get(0);
        check(r3.timings != null && att3.note.startsWith("first "), "FIRST_PART note='" + att3.note + "'");

        // 4. images: placeholder without vision, engine error with vision on a text-only engine
        Conversation c4 = store.create();
        Conversation.Message u4 = new Conversation.Message("user", "What is in the photo?");
        Attachment img = new Attachment();
        img.kind = Attachment.Kind.IMAGE;
        img.name = "cat.jpg";
        img.pendingBytes = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00};
        u4.attachments.add(img);
        c4.messages.add(u4);
        JSONArray b4 = new ChatSession(store, client).buildMessages(c4, o);
        check(b4.getJSONObject(1).getString("content").contains("cannot see images"), "image becomes a note when the model has no vision");
        ChatSession.Options ov = new ChatSession.Options();
        ov.ctx = 2048;
        ov.maxTokens = 8;
        ov.vision = true;
        JSONArray b5 = new ChatSession(store, client).buildMessages(c4, ov);
        Object content5 = b5.getJSONObject(0).get("content");
        check(content5 instanceof JSONArray && ((JSONArray) content5).getJSONObject(0).getString("type").equals("image_url"),
                "vision on: content array with image_url first");
        String err = null;
        try {
            new ChatSession(store, client).run(c4, ov, ChatSession.LongMode.FULL, null);
        } catch (java.io.IOException e) {
            err = e.getMessage();
        }
        check(err != null && err.contains("image input is not supported"), "text-only engine rejects images with a clear error: " + err);

        // 5. trimming long history
        Conversation c5 = store.create();
        for (int i = 0; i < 40; i++) {
            c5.messages.add(new Conversation.Message("user", "Question " + i + " " + "lorem ipsum dolor sit amet ".repeat(10)));
            c5.messages.add(new Conversation.Message("assistant", "Answer " + i + " " + "consectetur adipiscing elit ".repeat(10)));
        }
        c5.messages.add(new Conversation.Message("user", "Final question?"));
        ChatSession s5 = new ChatSession(store, client);
        JSONArray b6 = s5.buildMessages(c5, o);
        check(s5.lastTrimmed && b6.getJSONObject(1).getString("role").equals("user")
                && b6.getJSONObject(b6.length() - 1).getString("content").equals("Final question?"),
                "old turns trimmed (" + (b6.length() - 1) + " of " + c5.messages.size() + " kept), starts with user, ends with newest");

        // 6. list / rename / delete
        store.save(c3);
        store.save(c4);
        List<ChatStore.Summary> list = store.list();
        check(list.size() == 4 && list.get(0).id.equals(c4.id), "list sorted by last update (" + list.size() + " chats)");
        store.rename(c2.id, "Benchmark analysis");
        List<ChatStore.Summary> l2 = store.list();
        check(l2.get(0).id.equals(c4.id) && store.load(c2.id).title.equals("Benchmark analysis"), "rename keeps order");
        check(l2.stream().anyMatch(x -> x.searchText.contains("bench.log")), "search text includes attachment names");
        store.delete(c.id);
        check(store.list().size() == 3 && !new File(root, c.id).exists(), "delete removes chat folder");
        String md = c2.toMarkdown();
        check(md.startsWith("# ") && md.contains("bench.log"), "markdown export");
        check(store.deleteAll() == 3 && store.list().isEmpty(), "delete all");

        System.out.println("\n" + pass + " passed, " + fail + " failed");
        System.exit(fail == 0 ? 0 : 1);
    }
}
