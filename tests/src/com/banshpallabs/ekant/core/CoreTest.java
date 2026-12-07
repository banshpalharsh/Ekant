package com.banshpallabs.ekant.core;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.atomic.AtomicInteger;

/** JVM tests for the pure-Java core against a real llama-server built from the same commit. */
public class CoreTest {
    static int failures = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "PASS  " : "FAIL  ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] a) throws Exception {
        String model = a[0];
        int port = Integer.parseInt(a[1]);
        String vocabDir = a[2];

        // ---- GGUF reader ----
        GgufInfo g = GgufReader.read(new File(model));
        check("llama".equals(g.architecture), "gguf arch = " + g.architecture);
        check(g.blockCount == 2 && g.embeddingLength == 128 && g.headCount == 4, "gguf dims " + g.blockCount + "/" + g.embeddingLength + "/" + g.headCount);
        check(g.headCountKv != null && g.headCountKv[0] == 2, "gguf head_count_kv");
        check(g.contextLength == 4096, "gguf ctx = " + g.contextLength);
        check(g.hasChatTemplate(), "gguf chat template present");
        check("F16".equals(g.quantName()), "gguf quant = " + g.quantName());
        check(g.kvBytesPerToken(2.0) == 2 * 2 * (32 + 32) * 2, "kv bytes/token f16 = " + g.kvBytesPerToken(2.0));
        check("TinyTest-Random-64d".equals(g.name), "gguf name = " + g.name);
        for (String v : new String[]{"ggml-vocab-qwen2.gguf", "ggml-vocab-gemma-4.gguf", "ggml-vocab-llama-bpe.gguf"}) {
            long t0 = System.nanoTime();
            GgufInfo vi = GgufReader.read(new File(vocabDir, v));
            check(vi.architecture != null && vi.blockCount > 0, v + " -> " + vi.architecture + " layers=" + vi.blockCount
                    + " ctx=" + vi.contextLength + " (" + (System.nanoTime() - t0) / 1_000_000 + " ms)");
        }
        boolean rejected = false;
        try {
            GgufReader.read(new java.io.ByteArrayInputStream("<html>gated</html>".getBytes()));
        } catch (java.io.IOException e) {
            rejected = true;
        }
        check(rejected, "non-GGUF rejected");

        // ---- memory planner ----
        long ram8 = 8L * MemoryPlanner.GB;
        long q4_1_5b = 1_117_320_736L;
        check(MemoryPlanner.fit(MemoryPlanner.need(q4_1_5b, null, 4096, true), ram8) == MemoryPlanner.Fit.GREAT, "1.5B Q4 fits 8GB great");
        check(MemoryPlanner.fit(MemoryPlanner.need(3_041_378_400L, null, 4096, true), 4L * MemoryPlanner.GB) == MemoryPlanner.Fit.TOO_BIG, "3GB model too big for 4GB");
        int bc = MemoryPlanner.bestContext(new File(model).length(), g, 8192, ram8, true);
        check(bc == 4096, "bestContext capped at trained ctx = " + bc);
        System.out.println("      maxComfortableModel(6GB) = " + MemoryPlanner.human(MemoryPlanner.maxComfortableModel(6L * MemoryPlanner.GB)));

        // ---- engine client ----
        LlamaClient c = new LlamaClient("127.0.0.1", port, null);
        check(c.health(), "engine /health");
        check("TinyTest Random".equals(c.props().optString("model_alias")), "props alias");

        String sys = "You are a helpful assistant running fully offline on the user's phone. " +
                "Follow these rules carefully. ".repeat(30);
        JSONArray msgs = new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", sys))
                .put(new JSONObject().put("role", "user").put("content", "Hello there, who are you?"));
        AtomicInteger progressEvents = new AtomicInteger();
        StringBuilder streamed = new StringBuilder();
        LlamaClient.StreamListener l = new LlamaClient.StreamListener() {
            public void onPromptProgress(int p, int t, int cached) { progressEvents.incrementAndGet(); }
            public void onReasoning(String d) { }
            public void onContent(String d) { streamed.append(d); }
        };
        JSONObject body = new JSONObject().put("messages", msgs).put("max_tokens", 24).put("temperature", 0.7)
                .put("top_p", 0.95).put("top_k", 40).put("min_p", 0.05).put("repeat_penalty", 1.05)
                .put("chat_template_kwargs", new JSONObject().put("enable_thinking", false));
        LlamaClient.Result r1 = c.chat(body, l);
        check(r1.timings != null && r1.timings.predictedN > 0, "turn 1 streamed " + (r1.timings == null ? 0 : r1.timings.predictedN) + " tokens, finish=" + r1.finishReason);
        check(streamed.toString().equals(r1.content.toString()) && r1.content.length() > 0, "listener received same content as result");
        check(progressEvents.get() > 0, "prompt progress events: " + progressEvents.get());
        System.out.println("      turn1: " + r1.timings.summary());

        msgs.put(new JSONObject().put("role", "assistant").put("content", r1.content.toString()));
        msgs.put(new JSONObject().put("role", "user").put("content", "And a second question?"));
        LlamaClient.Result r2 = c.chat(new JSONObject(body.toString()).put("messages", msgs), l);
        check(r2.timings != null && r2.timings.cacheN > r1.timings.promptN / 2,
                "turn 2 reused KV cache: cache_n=" + r2.timings.cacheN + " new prompt_n=" + r2.timings.promptN);
        System.out.println("      turn2: " + r2.timings.summary());

        // ---- prompt snapshot (slot save / restore) ----
        JSONObject saved = c.slotSave("snap_test_abc123.bin");
        check(saved.optInt("n_saved") > 0, "slot save n_saved=" + saved.optInt("n_saved"));
        JSONObject restored = c.slotRestore("snap_test_abc123.bin");
        check(restored.optInt("n_restored") == saved.optInt("n_saved"), "slot restore n_restored=" + restored.optInt("n_restored"));
        JSONArray fresh = new JSONArray().put(msgs.get(0)).put(new JSONObject().put("role", "user").put("content", "New chat, new question"));
        LlamaClient.Result r3 = c.chat(new JSONObject(body.toString()).put("messages", fresh), l);
        check(r3.timings.cacheN > 100, "new chat after restore reuses system prompt: cache_n=" + r3.timings.cacheN);

        // ---- benchmark style request (no cache) ----
        LlamaClient.Result rb = c.chat(new JSONObject(body.toString()).put("messages", fresh).put("cache_prompt", false)
                .put("max_tokens", 16).put("ignore_eos", true), null);
        check(rb.timings.cacheN == 0 && rb.timings.predictedN == 16, "benchmark: cache off, 16 tokens (cache_n=" + rb.timings.cacheN + ", n=" + rb.timings.predictedN + ")");

        // ---- cancel mid-generation ----
        final LlamaClient.Result[] holder = new LlamaClient.Result[1];
        Thread t = new Thread(() -> {
            try {
                holder[0] = c.chat(new JSONObject(body.toString()).put("max_tokens", 1500).put("ignore_eos", true), null);
            } catch (Exception e) {
                System.out.println("      cancel thread error: " + e);
            }
        });
        t.start();
        Thread.sleep(400);
        c.cancel();
        t.join(10000);
        check(holder[0] != null && holder[0].cancelled && !t.isAlive(), "cancel stops streaming");
        Thread.sleep(300);
        LlamaClient.Result r4 = c.chat(new JSONObject(body.toString()).put("max_tokens", 4), null);
        check(r4.timings != null && r4.timings.predictedN > 0, "engine usable after cancel");

        // ---- error surface ----
        boolean errored = false;
        try {
            c.chat(new JSONObject().put("messages", "not-an-array"), null);
        } catch (java.io.IOException e) {
            errored = true;
            System.out.println("      error text: " + e.getMessage());
        }
        check(errored, "bad request surfaces engine error");

        // ---- HF helpers ----
        check(HfApi.resolveUrl("unsloth/Qwen3-0.6B-GGUF", "Qwen3-0.6B-Q4_K_M.gguf")
                .equals("https://huggingface.co/unsloth/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_K_M.gguf?download=true"), "HF resolve url");
        check(HfApi.encodePath("a/b c+d.gguf").equals("a/b%20c%2Bd.gguf"), "HF path encoding");

        System.out.println(failures == 0 ? "\nALL TESTS PASSED" : "\n" + failures + " FAILURE(S)");
        System.exit(failures == 0 ? 0 : 1);
    }
}
