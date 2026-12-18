#include <jni.h>
#include <atomic>
#include <algorithm>
#include <cstdint>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include "llama.h"

namespace {
struct Session {
    llama_model *model = nullptr;
    std::atomic<bool> cancelled{false};
    int context = 2048;
    ~Session() { if (model) llama_model_free(model); }
};
std::once_flag backend_once;

Session &session(jlong handle) {
    if (!handle) throw std::runtime_error("Inference engine is closed");
    return *reinterpret_cast<Session *>(handle);
}
void fail(JNIEnv *env, const char *message) {
    if (!env->ExceptionCheck()) {
        jclass type = env->FindClass("java/lang/IllegalStateException");
        if (type) env->ThrowNew(type, message);
    }
}
std::string bytes(JNIEnv *env, jbyteArray value) {
    if (!value) throw std::runtime_error("Missing UTF-8 input");
    auto size = env->GetArrayLength(value);
    std::string result(static_cast<size_t>(size), '\0');
    env->GetByteArrayRegion(value, 0, size, reinterpret_cast<jbyte *>(result.data()));
    if (env->ExceptionCheck()) throw std::runtime_error("Unable to read input");
    return result;
}
bool progress(float, void *data) {
    return !static_cast<Session *>(data)->cancelled.load();
}
bool abort_decode(void *data) {
    return static_cast<Session *>(data)->cancelled.load();
}
void check_cancel(Session &s) {
    if (s.cancelled.load()) throw std::runtime_error("Operation cancelled");
}
std::string piece(const llama_vocab *vocab, llama_token token) {
    std::vector<char> buffer(128);
    int n = llama_token_to_piece(vocab, token, buffer.data(), static_cast<int>(buffer.size()), 0, false);
    if (n < 0) {
        buffer.resize(static_cast<size_t>(-n));
        n = llama_token_to_piece(vocab, token, buffer.data(), static_cast<int>(buffer.size()), 0, false);
    }
    if (n < 0) throw std::runtime_error("Token decoding failed");
    return std::string(buffer.data(), static_cast<size_t>(n));
}
}
extern "C" JNIEXPORT jlong JNICALL
Java_dev_duann2d_mobilocalai_NativeEngine_create(JNIEnv *env, jclass) {
    try { return reinterpret_cast<jlong>(new Session()); }
    catch (const std::exception &e) { fail(env, e.what()); return 0; }
}
extern "C" JNIEXPORT void JNICALL
Java_dev_duann2d_mobilocalai_NativeEngine_setCancelled(JNIEnv *, jclass, jlong handle, jboolean cancelled) {
    if (handle) reinterpret_cast<Session *>(handle)->cancelled.store(cancelled == JNI_TRUE);
}
extern "C" JNIEXPORT void JNICALL
Java_dev_duann2d_mobilocalai_NativeEngine_destroy(JNIEnv *, jclass, jlong handle) {
    delete reinterpret_cast<Session *>(handle);
}
extern "C" JNIEXPORT void JNICALL
Java_dev_duann2d_mobilocalai_NativeEngine_unloadNative(JNIEnv *env, jclass, jlong handle) {
    try {
        auto &s = session(handle);
        if (s.model) llama_model_free(s.model);
        s.model = nullptr;
    } catch (const std::exception &e) { fail(env, e.what()); }
}
extern "C" JNIEXPORT void JNICALL
Java_dev_duann2d_mobilocalai_NativeEngine_loadNative(JNIEnv *env, jclass, jlong handle, jbyteArray path, jint context) {
    try {
        auto &s = session(handle);
        check_cancel(s);
        if (context < 512 || context > 4096) throw std::runtime_error("Invalid context length");
        std::call_once(backend_once, [] { llama_backend_init(); });
        if (s.model) llama_model_free(s.model);
        s.model = nullptr;
        auto params = llama_model_default_params();
        params.n_gpu_layers = 0;
        params.progress_callback = progress;
        params.progress_callback_user_data = &s;
        auto p = bytes(env, path);
        std::unique_ptr<llama_model, decltype(&llama_model_free)> loaded(
            llama_model_load_from_file(p.c_str(), params), llama_model_free);
        check_cancel(s);
        if (!loaded) throw std::runtime_error("Unable to load GGUF model");
        s.model = loaded.release();
        s.context = context;
    } catch (const std::exception &e) { fail(env, e.what()); }
}
extern "C" JNIEXPORT jint JNICALL
Java_dev_duann2d_mobilocalai_NativeEngine_countTokensNative(JNIEnv *env, jclass, jlong handle, jbyteArray prompt) {
    try {
        auto &s = session(handle);
        check_cancel(s);
        if (!s.model) throw std::runtime_error("Load a model first");
        auto input = bytes(env, prompt);
        if (input.empty() || input.size() > 65536) throw std::runtime_error("Prompt is too long");
        std::vector<llama_token> tokens(static_cast<size_t>(s.context));
        auto n = llama_tokenize(llama_model_get_vocab(s.model), input.data(), static_cast<int>(input.size()),
                                tokens.data(), static_cast<int>(tokens.size()), false, true);
        return n < 0 ? -n : n;
    } catch (const std::exception &e) { fail(env, e.what()); return 0; }
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_dev_duann2d_mobilocalai_NativeEngine_generateNative(JNIEnv *env, jclass, jlong handle,
                                                       jbyteArray prompt, jint max_tokens, jint threads) {
    try {
        auto &s = session(handle);
        check_cancel(s);
        if (!s.model) throw std::runtime_error("Load a model first");
        if (max_tokens < 1 || max_tokens > 512 || threads < 1 || threads > 8) {
            throw std::runtime_error("Invalid generation settings");
        }
        auto input = bytes(env, prompt);
        const auto *vocab = llama_model_get_vocab(s.model);
        if (input.empty() || input.size() > 65536) throw std::runtime_error("Prompt is too long");
        std::vector<llama_token> tokens(static_cast<size_t>(s.context));
        auto n = llama_tokenize(vocab, input.data(), static_cast<int>(input.size()), tokens.data(),
                                static_cast<int>(tokens.size()), false, true);
        if (n <= 0 || n + max_tokens > s.context) throw std::runtime_error("Conversation exceeds context; try a shorter message.");
        tokens.resize(static_cast<size_t>(n));
        auto cp = llama_context_default_params();
        cp.n_ctx = s.context;
        cp.n_batch = 256;
        cp.n_ubatch = 128;
        cp.n_threads = threads;
        cp.n_threads_batch = threads;
        cp.n_seq_max = 1;
        cp.offload_kqv = false;
        cp.abort_callback = abort_decode;
        cp.abort_callback_data = &s;
        std::unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(s.model, cp), llama_free);
        if (!ctx) throw std::runtime_error("Not enough memory for inference context");
        auto params = llama_sampler_chain_default_params();
        std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(llama_sampler_chain_init(params), llama_sampler_free);
        if (!sampler) throw std::runtime_error("Sampler initialization failed");
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_k(40));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_top_p(0.95f, 1));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_temp(0.7f));
        llama_sampler_chain_add(sampler.get(), llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
        for (int offset = 0; offset < n; offset += 256) {
            check_cancel(s);
            auto batch = llama_batch_get_one(tokens.data()+offset, std::min(256, n-offset));
            if (llama_decode(ctx.get(), batch) != 0) {
                check_cancel(s);
                throw std::runtime_error("Prompt decoding failed");
            }
        }
        std::string result;
        for (int i = 0; i < max_tokens; ++i) {
            check_cancel(s);
            auto token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
            if (llama_vocab_is_eog(vocab, token)) break;
            result += piece(vocab, token);
            if (i + 1 < max_tokens) {
                auto next = llama_batch_get_one(&token, 1);
                if (llama_decode(ctx.get(), next) != 0) {
                    check_cancel(s);
                    throw std::runtime_error("Token decoding failed");
                }
            }
        }
        check_cancel(s);
        jbyteArray out = env->NewByteArray(static_cast<jsize>(result.size()));
        if (out) env->SetByteArrayRegion(out, 0, static_cast<jsize>(result.size()),
                                        reinterpret_cast<const jbyte *>(result.data()));
        return out;
    } catch (const std::exception &e) { fail(env, e.what()); return nullptr; }
}
