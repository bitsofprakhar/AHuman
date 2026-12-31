// JNI bridge between AHuman's Kotlin model manager and llama.cpp.
//
// Privacy notes:
//  - llama.cpp's logging is silenced so no prompt/model text can reach logcat.
//  - Prompts and outputs cross the JNI boundary as UTF-8 byte arrays, which
//    keeps Devanagari and emoji intact (modified UTF-8 would corrupt them).
//  - One native handle owns one loaded model + context. Generation is
//    serialised per handle and can be cancelled cooperatively.

#include <jni.h>
#include "llama.h"
#include "ggml.h"

#include <atomic>
#include <mutex>
#include <string>
#include <vector>

namespace {

void silent_log(enum ggml_log_level, const char *, void *) {}

struct LlamaHandle {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    int32_t n_ctx = 2048;
    std::atomic<bool> cancel{false};
    std::mutex gen_mutex;
    std::string last_error;
};

bool abort_callback(void * data) {
    return static_cast<std::atomic<bool> *>(data)->load();
}

std::string bytes_to_string(JNIEnv * env, jbyteArray arr) {
    if (arr == nullptr) return {};
    const jsize len = env->GetArrayLength(arr);
    if (len <= 0) return {};
    std::string out(static_cast<size_t>(len), '\0');
    env->GetByteArrayRegion(arr, 0, len, reinterpret_cast<jbyte *>(&out[0]));
    return out;
}

jbyteArray string_to_bytes(JNIEnv * env, const std::string & s) {
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(s.size()));
    if (arr == nullptr) return nullptr;
    if (!s.empty()) {
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(s.size()),
                                reinterpret_cast<const jbyte *>(s.data()));
    }
    return arr;
}

std::string jstring_to_string(JNIEnv * env, jstring s) {
    if (s == nullptr) return {};
    const char * chars = env->GetStringUTFChars(s, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(s, chars);
    return out;
}

} // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ahuman_assistant_ai_model_NativeLlama_nativeInit(JNIEnv *, jobject) {
    static std::once_flag once;
    std::call_once(once, []() {
        llama_log_set(silent_log, nullptr);
        llama_backend_init();
    });
    return JNI_TRUE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_ahuman_assistant_ai_model_NativeLlama_nativeLoadModel(
        JNIEnv * env, jobject, jstring jpath, jint n_ctx, jint n_threads) {
    static std::once_flag once;
    std::call_once(once, []() {
        llama_log_set(silent_log, nullptr);
        llama_backend_init();
    });

    const std::string path = jstring_to_string(env, jpath);
    if (path.empty()) return 0;

    auto * h = new LlamaHandle();
    h->n_ctx = n_ctx > 0 ? n_ctx : 2048;

    llama_model_params mp = llama_model_default_params();
    mp.n_gpu_layers = 0; // CPU only; no GPU backend is compiled in.
    h->model = llama_model_load_from_file(path.c_str(), mp);
    if (h->model == nullptr) {
        h->last_error = "model_load_failed";
        delete h;
        return 0;
    }
    h->vocab = llama_model_get_vocab(h->model);

    const int threads = n_threads > 0 ? n_threads : 4;
    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = static_cast<uint32_t>(h->n_ctx);
    cp.n_batch = 512;
    cp.n_ubatch = 512;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    cp.no_perf = true;

    h->ctx = llama_init_from_model(h->model, cp);
    if (h->ctx == nullptr) {
        llama_model_free(h->model);
        h->last_error = "context_init_failed";
        delete h;
        return 0;
    }
    llama_set_n_threads(h->ctx, threads, threads);
    return reinterpret_cast<jlong>(h);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ahuman_assistant_ai_model_NativeLlama_nativeGenerate(
        JNIEnv * env, jobject, jlong handle,
        jbyteArray jsystem, jbyteArray juser,
        jint max_tokens, jfloat temperature, jfloat top_p, jint seed) {
    auto * h = reinterpret_cast<LlamaHandle *>(handle);
    if (h == nullptr || h->ctx == nullptr || h->model == nullptr) {
        return string_to_bytes(env, "");
    }

    std::lock_guard<std::mutex> lock(h->gen_mutex);
    h->cancel.store(false);
    h->last_error.clear();

    const std::string system_prompt = bytes_to_string(env, jsystem);
    const std::string user_prompt = bytes_to_string(env, juser);
    if (user_prompt.empty()) {
        h->last_error = "empty_prompt";
        return string_to_bytes(env, "");
    }

    // ---- apply the model's own chat template (fallback: ChatML) -----------
    const char * tmpl = llama_model_chat_template(h->model, nullptr);
    if (tmpl == nullptr) tmpl = "chatml";

    llama_chat_message msgs[2];
    size_t n_msg = 0;
    if (!system_prompt.empty()) {
        msgs[n_msg++] = {"system", system_prompt.c_str()};
    }
    msgs[n_msg++] = {"user", user_prompt.c_str()};

    std::string prompt;
    std::vector<char> buf((system_prompt.size() + user_prompt.size()) * 2 + 2048);
    int32_t need = llama_chat_apply_template(tmpl, msgs, n_msg, true, buf.data(),
                                             static_cast<int32_t>(buf.size()));
    if (need < 0) {
        prompt = "<|im_start|>system\n" + system_prompt +
                 "<|im_end|>\n<|im_start|>user\n" + user_prompt +
                 "<|im_end|>\n<|im_start|>assistant\n";
    } else {
        if (static_cast<size_t>(need) > buf.size()) {
            buf.resize(static_cast<size_t>(need));
            need = llama_chat_apply_template(tmpl, msgs, n_msg, true, buf.data(),
                                             static_cast<int32_t>(buf.size()));
        }
        if (need > 0) prompt.assign(buf.data(), static_cast<size_t>(need));
    }

    // ---- tokenize ----------------------------------------------------------
    const int32_t n_prompt = -llama_tokenize(h->vocab, prompt.c_str(),
                                             static_cast<int32_t>(prompt.size()),
                                             nullptr, 0, true, true);
    if (n_prompt <= 0) {
        h->last_error = "tokenize_failed";
        return string_to_bytes(env, "");
    }
    if (n_prompt >= h->n_ctx - 16) {
        h->last_error = "prompt_too_long";
        return string_to_bytes(env, "");
    }
    int32_t max_new = max_tokens > 0 ? max_tokens : 64;
    if (n_prompt + max_new > h->n_ctx - 1) {
        max_new = h->n_ctx - n_prompt - 1;
    }
    if (max_new <= 0) {
        h->last_error = "prompt_too_long";
        return string_to_bytes(env, "");
    }

    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(h->vocab, prompt.c_str(), static_cast<int32_t>(prompt.size()),
                       tokens.data(), n_prompt, true, true) < 0) {
        h->last_error = "tokenize_failed";
        return string_to_bytes(env, "");
    }

    llama_memory_clear(llama_get_memory(h->ctx), true);
    llama_set_abort_callback(h->ctx, abort_callback, &h->cancel);

    // ---- sampler chain -----------------------------------------------------
    llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    llama_sampler * smpl = llama_sampler_chain_init(sparams);
    if (temperature <= 0.0f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(
                smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(h->vocab),
                                                   64, 1.1f, 0.0f, 0.0f));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(
                smpl, llama_sampler_init_top_p(top_p > 0.0f ? top_p : 0.9f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(static_cast<uint32_t>(seed)));
    }

    llama_batch_ext * batch = llama_batch_ext_init(h->ctx);
    auto set_batch = [&](const llama_token * toks, int32_t n, llama_pos pos0) {
        llama_batch_ext_clear(batch);
        for (int32_t i = 0; i < n; ++i) {
            const int32_t idx = llama_batch_ext_add_token(batch, 0, toks[i]);
            const llama_pos pos = pos0 + i;
            llama_batch_ext_set_pos(batch, idx, &pos);
        }
        llama_batch_ext_set_output_logits(batch, n - 1, true);
    };

    set_batch(tokens.data(), n_prompt, 0);

    std::string out;
    bool failed = false;
    if (llama_process(h->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
        h->last_error = "decode_failed";
        failed = true;
    }

    int32_t n_pos = n_prompt;
    if (!failed) {
        for (int32_t i = 0; i < max_new; ++i) {
            if (h->cancel.load()) {
                h->last_error = "cancelled";
                break;
            }
            const llama_token id = llama_sampler_sample(smpl, h->ctx, -1);
            if (llama_vocab_is_eog(h->vocab, id)) break;

            char piece[256];
            const int n = llama_token_to_piece(h->vocab, id, piece,
                                               static_cast<int32_t>(sizeof(piece)), 0, false);
            if (n > 0) out.append(piece, static_cast<size_t>(n));

            if (i + 1 >= max_new) break;

            set_batch(&id, 1, n_pos);
            n_pos += 1;
            if (llama_process(h->ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                h->last_error = "decode_failed";
                break;
            }
        }
    }

    llama_batch_ext_free(batch);
    llama_sampler_free(smpl);
    llama_set_abort_callback(h->ctx, nullptr, nullptr);
    return string_to_bytes(env, out);
}

extern "C" JNIEXPORT void JNICALL
Java_com_ahuman_assistant_ai_model_NativeLlama_nativeCancel(JNIEnv *, jobject, jlong handle) {
    auto * h = reinterpret_cast<LlamaHandle *>(handle);
    if (h != nullptr) h->cancel.store(true);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ahuman_assistant_ai_model_NativeLlama_nativeLastError(JNIEnv * env, jobject, jlong handle) {
    auto * h = reinterpret_cast<LlamaHandle *>(handle);
    if (h == nullptr) return string_to_bytes(env, "invalid_handle");
    return string_to_bytes(env, h->last_error);
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ahuman_assistant_ai_model_NativeLlama_nativeModelInfo(JNIEnv * env, jobject, jlong handle) {
    auto * h = reinterpret_cast<LlamaHandle *>(handle);
    if (h == nullptr || h->model == nullptr) return string_to_bytes(env, "");
    char desc[256];
    desc[0] = '\0';
    llama_model_desc(h->model, desc, sizeof(desc));
    std::string info(desc);
    info += "|ctx=" + std::to_string(h->n_ctx);
    info += "|params=" + std::to_string(llama_model_n_params(h->model));
    return string_to_bytes(env, info);
}

extern "C" JNIEXPORT void JNICALL
Java_com_ahuman_assistant_ai_model_NativeLlama_nativeFree(JNIEnv *, jobject, jlong handle) {
    auto * h = reinterpret_cast<LlamaHandle *>(handle);
    if (h == nullptr) return;
    h->cancel.store(true);
    {
        std::lock_guard<std::mutex> lock(h->gen_mutex);
        if (h->ctx != nullptr) llama_free(h->ctx);
        if (h->model != nullptr) llama_model_free(h->model);
        h->ctx = nullptr;
        h->model = nullptr;
        h->vocab = nullptr;
    }
    delete h;
}
