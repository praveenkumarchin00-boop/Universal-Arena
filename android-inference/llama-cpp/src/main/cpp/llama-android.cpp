#include <android/log.h>
#include <jni.h>
#include <unistd.h>

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <new>
#include <limits>
#include <iomanip>
#include <sstream>
#include <string>

#include "common.h"
#include "llama.h"

/**
 * Initial source code:
 * https://github.com/ggml-org/llama.cpp/blob/b6018/examples/llama.android/llama/src/main/cpp/llama-android.cpp
 */

#define TAG "llama-android.cpp"
#define LOGi(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGe(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#define JNI_METHOD(METHOD_NAME) \
  Java_ai_universalarena_inference_llamacpp_internal_LlamaNative_##METHOD_NAME

jclass la_int_var;
jmethodID la_int_var_value;
jmethodID la_int_var_inc;

std::string cached_token_chars;

bool is_valid_utf8(const char *string) {
  if (!string) {
    return true;
  }

  auto bytes = (const unsigned char *)string;
  int num;

  while (*bytes != 0x00) {
    if ((*bytes & 0x80) == 0x00) {
      // U+0000 to U+007F
      num = 1;
    } else if ((*bytes & 0xE0) == 0xC0) {
      // U+0080 to U+07FF
      num = 2;
    } else if ((*bytes & 0xF0) == 0xE0) {
      // U+0800 to U+FFFF
      num = 3;
    } else if ((*bytes & 0xF8) == 0xF0) {
      // U+10000 to U+10FFFF
      num = 4;
    } else {
      return false;
    }

    bytes += 1;
    for (int i = 1; i < num; ++i) {
      if ((*bytes & 0xC0) != 0x80) {
        return false;
      }
      bytes += 1;
    }
  }

  return true;
}

static void log_callback(ggml_log_level level, const char *text, void *) {
  const int priority = level == GGML_LOG_LEVEL_ERROR ? ANDROID_LOG_ERROR
                     : level == GGML_LOG_LEVEL_WARN  ? ANDROID_LOG_WARN
                     : level == GGML_LOG_LEVEL_INFO  ? ANDROID_LOG_INFO
                                                     : ANDROID_LOG_DEFAULT;
  __android_log_write(priority, TAG, text ? text : "");
}

extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(load_1model)(JNIEnv *env, jobject,
                                                           jstring filename) {
  llama_model_params model_params = llama_model_default_params();

  auto path_to_model = env->GetStringUTFChars(filename, nullptr);
  LOGi("Loading model from %s", path_to_model);

  auto model = llama_model_load_from_file(path_to_model, model_params);
  env->ReleaseStringUTFChars(filename, path_to_model);

  if (!model) {
    LOGe("load_model() failed");
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),
                  "load_model() failed");
    return 0;
  }

  return reinterpret_cast<jlong>(model);
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(free_1model)(JNIEnv *, jobject,
                                                          jlong model) {
  llama_model_free(reinterpret_cast<llama_model *>(model));
}

extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(new_1context)(JNIEnv *env,
                                                            jobject,
                                                            jlong jmodel) {
  auto model = reinterpret_cast<llama_model *>(jmodel);

  if (!model) {
    LOGe("new_context(): model cannot be null");
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),
                  "Model cannot be null");
    return 0;
  }

  int n_threads =
      std::max(1, std::min(8, (int)sysconf(_SC_NPROCESSORS_ONLN) - 2));
  LOGi("Using %d threads", n_threads);

  llama_context_params ctx_params = llama_context_default_params();

  ctx_params.n_ctx = 2048;
  ctx_params.n_threads = n_threads;
  ctx_params.n_threads_batch = n_threads;

  llama_context *context = llama_init_from_model(model, ctx_params);

  if (!context) {
    LOGe("llama_init_from_model() returned null)");
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),
                  "llama_init_from_model() returned null)");
    return 0;
  }

  return reinterpret_cast<jlong>(context);
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(free_1context)(JNIEnv *, jobject,
                                                            jlong context) {
  llama_free(reinterpret_cast<llama_context *>(context));
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(backend_1free)(JNIEnv *, jobject) {
  llama_backend_free();
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(log_1to_1android)(JNIEnv *,
                                                               jobject) {
  llama_log_set(log_callback, nullptr);
}

extern "C" JNIEXPORT jstring JNICALL JNI_METHOD(bench_1model)(
    JNIEnv *env, jobject, jlong context_pointer, jlong model_pointer,
    jlong batch_pointer, jint pp, jint tg, jint pl, jint nr) {
  auto pp_avg = 0.0;
  auto tg_avg = 0.0;
  auto pp_std = 0.0;
  auto tg_std = 0.0;

  const auto context = reinterpret_cast<llama_context *>(context_pointer);
  const auto model = reinterpret_cast<llama_model *>(model_pointer);
  const auto batch = reinterpret_cast<llama_batch *>(batch_pointer);

  const auto n_ctx = llama_n_ctx(context);

  LOGi("n_ctx = %d", n_ctx);

  int i, j;
  int nri;
  for (nri = 0; nri < nr; nri++) {
    LOGi("Benchmark prompt processing (pp)");

    common_batch_clear(*batch);

    const int n_tokens = pp;
    for (i = 0; i < n_tokens; i++) {
      common_batch_add(*batch, 0, i, {0}, false);
    }

    batch->logits[batch->n_tokens - 1] = true;
    llama_memory_clear(llama_get_memory(context), false);

    const auto t_pp_start = ggml_time_us();
    if (llama_decode(context, *batch) != 0) {
      LOGi("llama_decode() failed during prompt processing");
    }
    const auto t_pp_end = ggml_time_us();

    // bench text generation

    LOGi("Benchmark text generation (tg)");

    llama_memory_clear(llama_get_memory(context), false);
    const auto t_tg_start = ggml_time_us();
    for (i = 0; i < tg; i++) {
      common_batch_clear(*batch);
      for (j = 0; j < pl; j++) {
        common_batch_add(*batch, 0, i, {j}, true);
      }

      LOGi("llama_decode() text generation: %d", i);
      if (llama_decode(context, *batch) != 0) {
        LOGi("llama_decode() failed during text generation");
      }
    }

    const auto t_tg_end = ggml_time_us();

    llama_memory_clear(llama_get_memory(context), false);

    const auto t_pp = double(t_pp_end - t_pp_start) / 1000000.0;
    const auto t_tg = double(t_tg_end - t_tg_start) / 1000000.0;

    const auto speed_pp = double(pp) / t_pp;
    const auto speed_tg = double(pl * tg) / t_tg;

    pp_avg += speed_pp;
    tg_avg += speed_tg;

    pp_std += speed_pp * speed_pp;
    tg_std += speed_tg * speed_tg;

    LOGi("pp %f t/s, tg %f t/s", speed_pp, speed_tg);
  }

  pp_avg /= double(nr);
  tg_avg /= double(nr);

  if (nr > 1) {
    pp_std = sqrt(pp_std / double(nr - 1) -
                  pp_avg * pp_avg * double(nr) / double(nr - 1));
    tg_std = sqrt(tg_std / double(nr - 1) -
                  tg_avg * tg_avg * double(nr) / double(nr - 1));
  } else {
    pp_std = 0;
    tg_std = 0;
  }

  char model_desc[128];
  llama_model_desc(model, model_desc, sizeof(model_desc));

  const auto model_size =
      double(llama_model_size(model)) / 1024.0 / 1024.0 / 1024.0;
  const auto model_n_params = double(llama_model_n_params(model)) / 1e9;

  const auto backend = "(Android)";  // TODO: What should this be?

  std::stringstream result;
  result << std::setprecision(2);
  result << "| model | size | params | backend | test | t/s |\n";
  result << "| --- | --- | --- | --- | --- | --- |\n";
  result << "| " << model_desc << " | " << model_size << "GiB | "
         << model_n_params << "B | " << backend << " | pp " << pp << " | "
         << pp_avg << " ± " << pp_std << " |\n";
  result << "| " << model_desc << " | " << model_size << "GiB | "
         << model_n_params << "B | " << backend << " | tg " << tg << " | "
         << tg_avg << " ± " << tg_std << " |\n";

  return env->NewStringUTF(result.str().c_str());
}

extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(new_1batch)(JNIEnv *env, jobject,
                                                          jint n_tokens,
                                                          jint embd,
                                                          jint n_seq_max) {
  if (n_tokens <= 0 || n_seq_max <= 0 || embd < 0) {
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),
                  "Invalid llama.cpp batch dimensions.");
    return 0;
  }

  auto *batch = new (std::nothrow) llama_batch{
      0, nullptr, nullptr, nullptr, nullptr, nullptr, nullptr,
  };
  if (!batch) {
    env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"),
                  "Unable to allocate llama.cpp batch.");
    return 0;
  }

  if (embd > 0) {
    batch->embd = static_cast<float *>(calloc(static_cast<size_t>(n_tokens) * embd, sizeof(float)));
  } else {
    batch->token = static_cast<llama_token *>(calloc(n_tokens, sizeof(llama_token)));
  }
  batch->pos = static_cast<llama_pos *>(calloc(n_tokens, sizeof(llama_pos)));
  batch->n_seq_id = static_cast<int32_t *>(calloc(n_tokens, sizeof(int32_t)));
  batch->seq_id = static_cast<llama_seq_id **>(calloc(n_tokens, sizeof(llama_seq_id *)));
  batch->logits = static_cast<int8_t *>(calloc(n_tokens, sizeof(int8_t)));

  bool ok = (embd > 0 ? batch->embd != nullptr : batch->token != nullptr) &&
            batch->pos && batch->n_seq_id && batch->seq_id && batch->logits;
  if (ok) {
    for (int i = 0; i < n_tokens; ++i) {
      batch->seq_id[i] = static_cast<llama_seq_id *>(calloc(n_seq_max, sizeof(llama_seq_id)));
      if (!batch->seq_id[i]) { ok = false; break; }
    }
  }

  if (!ok) {
    if (batch->seq_id) {
      for (int i = 0; i < n_tokens; ++i) free(batch->seq_id[i]);
    }
    free(batch->seq_id);
    free(batch->n_seq_id);
    free(batch->pos);
    free(batch->token);
    free(batch->embd);
    free(batch->logits);
    delete batch;
    env->ThrowNew(env->FindClass("java/lang/OutOfMemoryError"),
                  "Unable to allocate llama.cpp batch buffers.");
    return 0;
  }

  return reinterpret_cast<jlong>(batch);
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(free_1batch)(JNIEnv *, jobject,
                                                          jlong batch_pointer,
                                                          jint n_tokens) {
  const auto batch = reinterpret_cast<llama_batch *>(batch_pointer);
  if (!batch) return;
  if (batch->seq_id) {
    for (int i = 0; i < n_tokens; ++i) free(batch->seq_id[i]);
  }
  free(batch->seq_id);
  free(batch->n_seq_id);
  free(batch->pos);
  free(batch->token);
  free(batch->embd);
  free(batch->logits);
  delete batch;
}

extern "C" JNIEXPORT jlong JNICALL JNI_METHOD(new_1sampler)(JNIEnv *, jobject,
                                                            jint top_k,
                                                            jfloat top_p,
                                                            jfloat temp) {
  auto sparams = llama_sampler_chain_default_params();
  sparams.no_perf = true;
  llama_sampler *smpl = llama_sampler_chain_init(sparams);

  if (temp == 0.0f || top_k == 1) {
    LOGi("Creating a greedy sampler");
    llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
  } else {
    LOGi("Creating a sampler with top_k=%d, top_p=%f, temp=%f", top_k, top_p,
         temp);
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(top_k));
    llama_sampler_chain_add(smpl,
                            llama_sampler_init_top_p(top_p, 1 /* min_keep */));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
  }

  return reinterpret_cast<jlong>(smpl);
}

extern "C" JNIEXPORT void JNICALL
JNI_METHOD(free_1sampler)(JNIEnv *, jobject, jlong sampler_pointer) {
  llama_sampler_free(reinterpret_cast<llama_sampler *>(sampler_pointer));
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(backend_1init)(JNIEnv *, jobject,
                                                            jboolean) {
  llama_backend_init();
}

extern "C" JNIEXPORT jstring JNICALL JNI_METHOD(system_1info)(JNIEnv *env,
                                                              jobject) {
  return env->NewStringUTF(llama_print_system_info());
}

// #define COMPLETION_DEBUG
extern "C" JNIEXPORT jint JNICALL JNI_METHOD(completion_1init)(
    JNIEnv *env, jobject, jlong context_pointer, jlong batch_pointer,
    jstring jtext, jboolean format_chat, jint n_len,
    jintArray prompt_token_size) {
  cached_token_chars.clear();

  const auto text = env->GetStringUTFChars(jtext, nullptr);
  const auto context = reinterpret_cast<llama_context *>(context_pointer);
  const auto batch = reinterpret_cast<llama_batch *>(batch_pointer);

  bool add_special = (format_chat == JNI_TRUE);
  // `parse_special = true` to avoid partitioning control and unknown tokens.
  const auto tokens_list =
      common_tokenize(context, text, add_special, /* parse_special= */ true);

  auto n_ctx = llama_n_ctx(context);
  auto n_kv_req = tokens_list.size() + n_len;
  jint *prompt_token_size_elements =
      env->GetIntArrayElements(prompt_token_size, nullptr);
  prompt_token_size_elements[0] = static_cast<int>(tokens_list.size());
  env->ReleaseIntArrayElements(prompt_token_size, prompt_token_size_elements,
                               0);
#ifdef COMPLETION_DEBUG
  LOGi("n_len = %d, n_ctx = %d, n_kv_req = %zu", n_len, n_ctx, n_kv_req);
#endif
  if (n_kv_req > n_ctx || tokens_list.size() > 4096) {
    env->ReleaseStringUTFChars(jtext, text);
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),
                  "Prompt exceeds the configured context or batch capacity.");
    return 0;
  }
#ifdef COMPLETION_DEBUG
  for (size_t i = 0; i < tokens_list.size(); ++i) {
    LOGi("token[%lu]: `%s`-> %d ", i,
         common_token_to_piece(context, tokens_list[i]).c_str(),
         tokens_list[i]);
  }
#endif
  common_batch_clear(*batch);

  if (tokens_list.empty()) {
    env->ReleaseStringUTFChars(jtext, text);
    env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"),
                  "Prompt did not produce any tokens.");
    return 0;
  }

  // Evaluate the initial prompt. Logits are required for its final token.
  for (auto i = 0; i < tokens_list.size(); i++) {
    common_batch_add(*batch, tokens_list[i], i, {0}, false);
  }
  batch->logits[batch->n_tokens - 1] = true;

  const auto decode_result = llama_decode(context, *batch);
  env->ReleaseStringUTFChars(jtext, text);
  if (decode_result != 0) {
    LOGe("llama_decode() failed during prompt evaluation: %d", decode_result);
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),
                  "llama.cpp could not evaluate the prompt.");
    return 0;
  }

  return batch->n_tokens;
}

extern "C" JNIEXPORT jstring JNICALL JNI_METHOD(completion_1loop)(
    JNIEnv *env, jobject, jlong context_pointer, jlong batch_pointer,
    jlong sampler_pointer, jint n_len, jobject intvar_ncur) {
  const auto context = reinterpret_cast<llama_context *>(context_pointer);
  const auto batch = reinterpret_cast<llama_batch *>(batch_pointer);
  const auto sampler = reinterpret_cast<llama_sampler *>(sampler_pointer);
  const auto model = llama_get_model(context);
  const auto vocab = llama_model_get_vocab(model);

  // Keep the class reference beyond this JNI call. GetObjectClass()
  // returns a local reference which becomes invalid when the call returns.
  if (!la_int_var) {
    jclass local_class = env->GetObjectClass(intvar_ncur);
    if (!local_class) return nullptr;
    la_int_var = static_cast<jclass>(env->NewGlobalRef(local_class));
    env->DeleteLocalRef(local_class);
    if (!la_int_var) return nullptr;
  }
  if (!la_int_var_value)
    la_int_var_value = env->GetMethodID(la_int_var, "getValue", "()I");
  if (!la_int_var_inc)
    la_int_var_inc = env->GetMethodID(la_int_var, "inc", "()V");

  // sample the most likely token
  const auto new_token_id = llama_sampler_sample(sampler, context, -1);

  const auto n_cur = env->CallIntMethod(intvar_ncur, la_int_var_value);
  if (llama_vocab_is_eog(vocab, new_token_id) || n_cur == n_len) {
    return nullptr;
  }

  auto new_token_chars = common_token_to_piece(context, new_token_id);
  cached_token_chars += new_token_chars;

  jstring new_token = nullptr;
  if (is_valid_utf8(cached_token_chars.c_str())) {
    new_token = env->NewStringUTF(cached_token_chars.c_str());
#ifdef COMPLETION_DEBUG
    LOGi("cached: %s, new_token_chars: `%s`, id: %d",
         cached_token_chars.c_str(), new_token_chars.c_str(), new_token_id);
#endif
    cached_token_chars.clear();
  } else {
    new_token = env->NewStringUTF("");
  }

  common_batch_clear(*batch);
  common_batch_add(*batch, new_token_id, n_cur, {0}, true);

  env->CallVoidMethod(intvar_ncur, la_int_var_inc);

  const auto decode_result = llama_decode(context, *batch);
  if (decode_result != 0) {
    LOGe("llama_decode() failed during token generation: %d", decode_result);
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),
                  "llama.cpp failed while generating the next token.");
    return nullptr;
  }

  return new_token;
}

extern "C" JNIEXPORT void JNICALL JNI_METHOD(kv_1cache_1clear)(JNIEnv *,
                                                               jobject,
                                                               jlong context) {
  llama_memory_clear(
      llama_get_memory(reinterpret_cast<llama_context *>(context)), true);
}
