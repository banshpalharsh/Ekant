package dev.banshpal.localmind.core;

/**
 * Use-case presets. Each one sets context size, sampling and a system prompt.
 *
 * Speed note: the system prompt costs prefill time only once. The engine keeps it in the KV
 * cache between turns and LocalMind also saves it to disk (prompt snapshot), so a long
 * instruction block no longer slows every message.
 */
public enum Preset {
    QUICK("quick", "⚡ Quick chat", 2048, 0.7, 0.95, 40, 0.05, 1.05, 512,
            "Short answers, smallest context, fastest replies.",
            "You are a helpful assistant running fully offline on the user's phone. Answer concisely and directly."),
    CODE("code", "💻 Coding", 4096, 0.2, 0.9, 40, 0.05, 1.0, 1024,
            "Low temperature, more room for code.",
            "You are an expert programming assistant. Give correct, minimal code in fenced code blocks with the language name. Explain only what is needed."),
    SUMMARIZE("summarize", "📄 Summarize", 8192, 0.3, 0.9, 40, 0.05, 1.05, 512,
            "Big context for pasting long text.",
            "You summarize text. Return a short title, then 3-7 bullet points with the key facts, then one line with the conclusion. Do not invent facts."),
    REASON("reason", "🧠 Reasoning", 4096, 0.6, 0.95, 20, 0.0, 1.0, 2048,
            "For thinking models (Qwen3, DeepSeek R1). Shows the thinking separately.",
            "You are a careful problem solver. Think step by step, then give a clear final answer."),
    CREATIVE("creative", "✍️ Creative", 4096, 0.95, 0.95, 60, 0.05, 1.1, 1024,
            "Higher temperature for stories, captions, ideas.",
            "You are a creative writer. Be vivid and original."),
    TRANSLATE("translate", "🌐 Translate", 2048, 0.2, 0.9, 40, 0.05, 1.0, 512,
            "Deterministic translation.",
            "You are a translator. Detect the source language and translate the user's text into the target language they ask for (default: English). Output only the translation.");

    public final String id;
    public final String title;
    public final int ctx;
    public final double temperature;
    public final double topP;
    public final int topK;
    public final double minP;
    public final double repeatPenalty;
    public final int maxTokens;
    public final String description;
    public final String defaultSystemPrompt;

    Preset(String id, String title, int ctx, double temperature, double topP, int topK, double minP,
           double repeatPenalty, int maxTokens, String description, String defaultSystemPrompt) {
        this.id = id;
        this.title = title;
        this.ctx = ctx;
        this.temperature = temperature;
        this.topP = topP;
        this.topK = topK;
        this.minP = minP;
        this.repeatPenalty = repeatPenalty;
        this.maxTokens = maxTokens;
        this.description = description;
        this.defaultSystemPrompt = defaultSystemPrompt;
    }

    public static Preset byId(String id) {
        for (Preset p : values()) if (p.id.equals(id)) return p;
        return QUICK;
    }
}
