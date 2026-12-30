// DeepSeek Harness mobile patch: only the CLIP tokenizer (SD1.x / SD2.x / SD-Turbo / SDXS)
// is bundled. The other tokenizers add ~25 MB to the APK and belong to models that do not
// fit on phones (SD3, Flux, Wan, Qwen-Image ...). Their loaders return an empty string.
#include "vocab.h"
#include "clip_merges.hpp"

std::string load_clip_merges() {
    std::string merges_utf8_str(reinterpret_cast<const char*>(clip_merges_utf8_c_str), sizeof(clip_merges_utf8_c_str));
    return merges_utf8_str;
}

std::string load_qwen2_merges() { return {}; }
std::string load_mistral_merges() { return {}; }
std::string load_mistral_vocab_json() { return {}; }
std::string load_t5_tokenizer_json() { return {}; }
std::string load_umt5_tokenizer_json() { return {}; }
std::string load_gemma_merges() { return {}; }
std::string load_gemma_vocab_json() { return {}; }
