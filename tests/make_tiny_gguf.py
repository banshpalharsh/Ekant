"""Create a tiny random-weight llama-architecture GGUF for protocol testing.

Usage: python3 -I make_tiny_gguf.py <llama.cpp dir> <out.gguf>
Takes the tokenizer from llama.cpp's models/ggml-vocab-llama-spm.gguf.
"""
import sys

llama_dir, out_path = sys.argv[1], sys.argv[2]
sys.path.insert(0, f"{llama_dir}/gguf-py")
import numpy as np  # noqa: E402
import gguf  # noqa: E402

src = gguf.GGUFReader(f"{llama_dir}/models/ggml-vocab-llama-spm.gguf")


def field_value(name):
    f = src.fields[name]
    t = f.types[0]
    if t == gguf.GGUFValueType.ARRAY:
        sub = f.types[1]
        if sub == gguf.GGUFValueType.STRING:
            return [bytes(f.parts[i]).decode("utf-8", errors="replace") for i in f.data]
        return [f.parts[i][0].item() for i in f.data]
    if t == gguf.GGUFValueType.STRING:
        return bytes(f.parts[f.data[0]]).decode("utf-8")
    return f.parts[f.data[0]][0].item()


tokens = field_value("tokenizer.ggml.tokens")
scores = field_value("tokenizer.ggml.scores")
ttypes = field_value("tokenizer.ggml.token_type")
n_vocab = len(tokens)

n_embd, n_head, n_head_kv, n_layer, n_ff, n_ctx = 128, 4, 2, 2, 256, 4096
head_dim = n_embd // n_head

w = gguf.GGUFWriter(out_path, "llama")
w.add_name("TinyTest-Random-64d")
w.add_size_label("5M")
w.add_block_count(n_layer)
w.add_context_length(n_ctx)
w.add_embedding_length(n_embd)
w.add_feed_forward_length(n_ff)
w.add_head_count(n_head)
w.add_head_count_kv(n_head_kv)
w.add_layer_norm_rms_eps(1e-5)
w.add_rope_dimension_count(head_dim)
w.add_vocab_size(n_vocab)
w.add_file_type(1)  # mostly F16
w.add_tokenizer_model("llama")
w.add_tokenizer_pre("default")
w.add_token_list(tokens)
w.add_token_scores(scores)
w.add_token_types(ttypes)
w.add_bos_token_id(field_value("tokenizer.ggml.bos_token_id"))
w.add_eos_token_id(field_value("tokenizer.ggml.eos_token_id"))
w.add_unk_token_id(field_value("tokenizer.ggml.unknown_token_id"))
w.add_add_bos_token(True)
w.add_chat_template(
    "{% for m in messages %}<|{{ m['role'] }}|>\n{{ m['content'] }}\n{% endfor %}"
    "{% if add_generation_prompt %}<|assistant|>\n{% endif %}"
)

rng = np.random.default_rng(0)


def t(name, *shape, dtype=np.float16, scale=0.02):
    w.add_tensor(name, (rng.standard_normal(shape) * scale).astype(dtype))


t("token_embd.weight", n_vocab, n_embd)
for i in range(n_layer):
    w.add_tensor(f"blk.{i}.attn_norm.weight", np.ones(n_embd, dtype=np.float32))
    t(f"blk.{i}.attn_q.weight", n_embd, n_embd)
    t(f"blk.{i}.attn_k.weight", n_head_kv * head_dim, n_embd)
    t(f"blk.{i}.attn_v.weight", n_head_kv * head_dim, n_embd)
    t(f"blk.{i}.attn_output.weight", n_embd, n_embd)
    w.add_tensor(f"blk.{i}.ffn_norm.weight", np.ones(n_embd, dtype=np.float32))
    t(f"blk.{i}.ffn_gate.weight", n_ff, n_embd)
    t(f"blk.{i}.ffn_up.weight", n_ff, n_embd)
    t(f"blk.{i}.ffn_down.weight", n_embd, n_ff)
w.add_tensor("output_norm.weight", np.ones(n_embd, dtype=np.float32))
t("output.weight", n_vocab, n_embd)

w.write_header_to_file()
w.write_kv_data_to_file()
w.write_tensors_to_file()
w.close()
print("wrote", out_path, "vocab", n_vocab)
