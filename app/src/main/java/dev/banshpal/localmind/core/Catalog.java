package dev.banshpal.localmind.core;

import java.util.Arrays;
import java.util.List;

/** Curated, ungated GGUF models that run well on phones. File names verified on Hugging Face. */
public final class Catalog {
    private Catalog() {}

    public static final class Entry {
        public final String title;
        public final String params;
        public final String repo;
        public final String file;
        public final long size;
        public final String bestFor;
        public final String note;

        Entry(String title, String params, String repo, String file, long size, String bestFor, String note) {
            this.title = title;
            this.params = params;
            this.repo = repo;
            this.file = file;
            this.size = size;
            this.bestFor = bestFor;
            this.note = note;
        }

        public String url() {
            return HfApi.resolveUrl(repo, file);
        }
    }

    public static final List<Entry> MODELS = Arrays.asList(
            new Entry("Qwen3 0.6B", "0.6B", "unsloth/Qwen3-0.6B-GGUF", "Qwen3-0.6B-Q4_K_M.gguf",
                    396_705_472L, "Quick chat, low-end phones", "Fastest. Has a thinking mode."),
            new Entry("LFM2 1.2B", "1.2B", "LiquidAI/LFM2-1.2B-GGUF", "LFM2-1.2B-Q4_K_M.gguf",
                    730_893_248L, "Quick chat, summaries", "Hybrid model built for phones: small KV cache, fast."),
            new Entry("Gemma 3 1B", "1B", "unsloth/gemma-3-1b-it-GGUF", "gemma-3-1b-it-Q4_K_M.gguf",
                    806_058_272L, "Chat, multilingual", "Google Gemma license."),
            new Entry("Llama 3.2 1B Instruct", "1B", "bartowski/Llama-3.2-1B-Instruct-GGUF",
                    "Llama-3.2-1B-Instruct-Q4_K_M.gguf", 807_694_464L, "Chat, summaries", "Meta Llama 3.2 license."),
            new Entry("SmolLM2 1.7B Instruct", "1.7B", "HuggingFaceTB/SmolLM2-1.7B-Instruct-GGUF",
                    "smollm2-1.7b-instruct-q4_k_m.gguf", 1_055_609_536L, "Chat, English", "Apache-2.0."),
            new Entry("Qwen3 1.7B", "1.7B", "unsloth/Qwen3-1.7B-GGUF", "Qwen3-1.7B-Q4_K_M.gguf",
                    1_107_409_472L, "Reasoning, chat", "Thinking model. Use the Reasoning preset."),
            new Entry("Qwen2.5 1.5B Instruct", "1.5B", "Qwen/Qwen2.5-1.5B-Instruct-GGUF",
                    "qwen2.5-1.5b-instruct-q4_k_m.gguf", 1_117_320_736L, "Chat, translation", "Apache-2.0, strong multilingual."),
            new Entry("Qwen2.5 Coder 1.5B", "1.5B", "Qwen/Qwen2.5-Coder-1.5B-Instruct-GGUF",
                    "qwen2.5-coder-1.5b-instruct-q4_k_m.gguf", 1_117_320_768L, "Coding", "Use the Coding preset."),
            new Entry("DeepSeek R1 Distill Qwen 1.5B", "1.5B", "unsloth/DeepSeek-R1-Distill-Qwen-1.5B-GGUF",
                    "DeepSeek-R1-Distill-Qwen-1.5B-Q4_K_M.gguf", 1_117_321_312L, "Math, step-by-step", "Always thinks first; slower answers."),
            new Entry("Llama 3.2 3B Instruct", "3B", "bartowski/Llama-3.2-3B-Instruct-GGUF",
                    "Llama-3.2-3B-Instruct-Q4_K_M.gguf", 2_019_377_696L, "Better quality chat", "Needs ~6 GB RAM phone."),
            new Entry("Qwen3 4B Instruct 2507", "4B", "unsloth/Qwen3-4B-Instruct-2507-GGUF",
                    "Qwen3-4B-Instruct-2507-Q4_K_M.gguf", 2_497_281_120L, "Best all-rounder", "Needs ~8 GB RAM phone."),
            new Entry("Phi-4 mini Instruct", "3.8B", "unsloth/Phi-4-mini-instruct-GGUF",
                    "Phi-4-mini-instruct-Q4_K_M.gguf", 2_491_874_272L, "Reasoning, English", "MIT license. Needs ~8 GB RAM."),
            new Entry("Gemma 3 4B", "4B", "unsloth/gemma-3-4b-it-GGUF", "gemma-3-4b-it-Q4_K_M.gguf",
                    2_489_894_016L, "Writing, multilingual", "Needs ~8 GB RAM."),
            new Entry("Gemma 4 E2B", "E2B", "unsloth/gemma-4-E2B-it-GGUF", "gemma-4-E2B-it-Q4_0.gguf",
                    3_041_378_400L, "Flagship phones", "Needs 8-12 GB RAM. Q4_0 picked for ARM speed.")
    );
}
