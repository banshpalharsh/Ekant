package dev.banshpal.localmind.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

/** Talks to the on-device llama-server over 127.0.0.1 (OpenAI-compatible API + llama.cpp extras). */
public final class LlamaClient {
    private final String base;
    private final String apiKey;
    private final AtomicReference<HttpURLConnection> active = new AtomicReference<>();
    private volatile boolean cancelled;

    public LlamaClient(String host, int port, String apiKey) {
        this.base = "http://" + host + ":" + port;
        this.apiKey = apiKey;
    }

    public static final class Timings {
        public int cacheN;
        public int promptN;
        public double promptMs;
        public double promptPerSec;
        public int predictedN;
        public double predictedMs;
        public double predictedPerSec;

        static Timings from(JSONObject t) {
            Timings x = new Timings();
            x.cacheN = t.optInt("cache_n");
            x.promptN = t.optInt("prompt_n");
            x.promptMs = t.optDouble("prompt_ms", 0);
            x.promptPerSec = t.optDouble("prompt_per_second", 0);
            x.predictedN = t.optInt("predicted_n");
            x.predictedMs = t.optDouble("predicted_ms", 0);
            x.predictedPerSec = t.optDouble("predicted_per_second", 0);
            return x;
        }

        public String summary() {
            StringBuilder sb = new StringBuilder();
            if (cacheN > 0) sb.append("♻ ").append(cacheN).append(" cached · ");
            sb.append(String.format(java.util.Locale.US, "prompt %d tok @ %.0f t/s · reply %d tok @ %.1f t/s",
                    promptN, Double.isNaN(promptPerSec) ? 0 : promptPerSec, predictedN,
                    Double.isNaN(predictedPerSec) ? 0 : predictedPerSec));
            return sb.toString();
        }
    }

    public interface StreamListener {
        /** Prefill progress, 0..1. Called while the model reads the prompt. */
        void onPromptProgress(int processed, int total, int cached);

        void onReasoning(String delta);

        void onContent(String delta);
    }

    public static final class Result {
        public final StringBuilder content = new StringBuilder();
        public final StringBuilder reasoning = new StringBuilder();
        public String finishReason;
        public Timings timings;
        public boolean cancelled;
    }

    public boolean health() {
        try {
            HttpURLConnection c = open("/health", "GET");
            c.setConnectTimeout(800);
            c.setReadTimeout(1500);
            int code = c.getResponseCode();
            c.disconnect();
            return code == 200;
        } catch (IOException e) {
            return false;
        }
    }

    public JSONObject props() throws IOException, JSONException {
        return new JSONObject(request("/props", "GET", null));
    }

    /** Save the KV cache of slot 0 (system prompt prefix) to a file in --slot-save-path. */
    public JSONObject slotSave(String filename) throws IOException, JSONException {
        return new JSONObject(request("/slots/0?action=save", "POST",
                new JSONObject().put("filename", filename).toString()));
    }

    public JSONObject slotRestore(String filename) throws IOException, JSONException {
        return new JSONObject(request("/slots/0?action=restore", "POST",
                new JSONObject().put("filename", filename).toString()));
    }

    public void cancel() {
        cancelled = true;
        HttpURLConnection c = active.get();
        if (c != null) c.disconnect(); // server aborts generation when the client disconnects
    }

    /** Streams a chat completion. Blocks until finished or cancelled. */
    public Result chat(JSONObject body, StreamListener listener) throws IOException, JSONException {
        cancelled = false;
        body.put("stream", true);
        if (!body.has("cache_prompt")) body.put("cache_prompt", true);
        if (!body.has("return_progress")) body.put("return_progress", true);
        Result result = new Result();
        HttpURLConnection c = open("/v1/chat/completions", "POST");
        active.set(c);
        try {
            c.setReadTimeout(0); // long prompts on slow phones can take minutes before the first token
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "text/event-stream");
            c.setChunkedStreamingMode(0);
            try (OutputStream os = c.getOutputStream()) {
                os.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code != 200) {
                throw new IOException(errorMessage(code, c.getErrorStream()));
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (cancelled) break;
                    if (!line.startsWith("data:")) continue;
                    String data = line.substring(5).trim();
                    if (data.isEmpty()) continue;
                    if ("[DONE]".equals(data)) break;
                    handleEvent(new JSONObject(data), listener, result);
                }
            }
        } catch (IOException e) {
            if (!cancelled) throw e;
        } finally {
            active.set(null);
            c.disconnect();
        }
        result.cancelled = cancelled;
        return result;
    }

    /** Parses one SSE event. Package-private for unit tests. */
    static void handleEvent(JSONObject ev, StreamListener listener, Result result) throws IOException {
        JSONObject err = ev.optJSONObject("error");
        if (err != null) throw new IOException(err.optString("message", err.toString()));
        JSONObject progress = ev.optJSONObject("prompt_progress");
        if (progress != null && listener != null) {
            listener.onPromptProgress(progress.optInt("processed"), progress.optInt("total"), progress.optInt("cache"));
        }
        JSONArray choices = ev.optJSONArray("choices");
        if (choices != null && choices.length() > 0) {
            JSONObject ch = choices.optJSONObject(0);
            JSONObject delta = ch.optJSONObject("delta");
            if (delta != null) {
                String reasoning = delta.isNull("reasoning_content") ? null : delta.optString("reasoning_content", null);
                if (reasoning != null && !reasoning.isEmpty()) {
                    result.reasoning.append(reasoning);
                    if (listener != null) listener.onReasoning(reasoning);
                }
                String content = delta.isNull("content") ? null : delta.optString("content", null);
                if (content != null && !content.isEmpty()) {
                    result.content.append(content);
                    if (listener != null) listener.onContent(content);
                }
            }
            if (!ch.isNull("finish_reason")) {
                String fr = ch.optString("finish_reason", null);
                if (fr != null && !fr.isEmpty()) result.finishReason = fr;
            }
        }
        JSONObject t = ev.optJSONObject("timings");
        if (t != null) result.timings = Timings.from(t);
    }

    private String request(String path, String method, String json) throws IOException {
        HttpURLConnection c = open(path, method);
        try {
            c.setReadTimeout(120000);
            if (json != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(json.getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = c.getResponseCode();
            if (code != 200) throw new IOException(errorMessage(code, c.getErrorStream()));
            return HfApi.readAll(c.getInputStream());
        } finally {
            c.disconnect();
        }
    }

    private HttpURLConnection open(String path, String method) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(3000);
        c.setUseCaches(false);
        if (apiKey != null && !apiKey.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + apiKey);
        return c;
    }

    private static String errorMessage(int code, InputStream err) {
        String body = "";
        try {
            if (err != null) body = HfApi.readAll(err);
            JSONObject o = new JSONObject(body);
            JSONObject e = o.optJSONObject("error");
            if (e != null) return e.optString("message", body);
        } catch (Exception ignored) {
        }
        return "Engine HTTP " + code + (body.isEmpty() ? "" : ": " + body);
    }
}
