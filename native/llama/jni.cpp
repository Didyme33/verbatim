// Pont JNI minimal vers llama.cpp : charger un GGUF, compléter un prompt brut, libérer.
// Sert à TranslateGemma (traduction « précision maximale », glouton) et aux résumés (échantillonnage
// léger). Appels bloquants ; progression et texte remontés au fil de l'eau par un écouteur facultatif.
#include <jni.h>
#include <android/log.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <string>
#include <vector>
#include "llama.h"

namespace {
struct Handle {
  llama_model *model = nullptr;
  llama_context *ctx = nullptr;
  llama_sampler *sampler = nullptr;
  std::atomic<bool> cancel{false};
  // Dernier appel : jetons lus / écrits et durées (ms) du préremplissage et de la génération.
  double stats[4] = {0, 0, 0, 0};
};

double now_ms() {
  return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

std::string str(JNIEnv *env, jstring s) {
  const char *c = env->GetStringUTFChars(s, nullptr);
  std::string out(c);
  env->ReleaseStringUTFChars(s, c);
  return out;
}

void fail(JNIEnv *env, const std::string &msg) {
  __android_log_print(ANDROID_LOG_ERROR, "Llm", "%s", msg.c_str());
  env->ThrowNew(env->FindClass("java/lang/RuntimeException"), msg.c_str());
}

// Les morceaux de jetons peuvent couper un caractère UTF-8 : NewStringUTF exige du (M)UTF-8 valide,
// on passe donc par un tableau d'octets décodé côté Kotlin.
jbyteArray bytes(JNIEnv *env, const std::string &s) {
  jbyteArray a = env->NewByteArray((jsize)s.size());
  env->SetByteArrayRegion(a, 0, (jsize)s.size(), (const jbyte *)s.data());
  return a;
}
}  // namespace

extern "C" {

/** [temperature] 0 = glouton (traduction) ; sinon pénalité de répétition + top-k/top-p + tirage à graine fixe. */
JNIEXPORT jlong JNICALL Java_com_didyme_verbatim_engine_Llm_nativeLoad(JNIEnv *env, jclass, jstring path, jint nCtx, jint nThreads, jfloat temperature) {
  static bool init = false;
  if (!init) { llama_backend_init(); init = true; }
  auto *h = new Handle();
  auto mp = llama_model_default_params();
  h->model = llama_model_load_from_file(str(env, path).c_str(), mp);
  if (!h->model) { delete h; fail(env, "Chargement du modèle impossible"); return 0; }
  auto cp = llama_context_default_params();
  cp.n_ctx = nCtx; cp.n_batch = std::min(512, (int)nCtx); cp.n_threads = nThreads; cp.n_threads_batch = nThreads;
  h->ctx = llama_init_from_model(h->model, cp);
  if (!h->ctx) { llama_model_free(h->model); delete h; fail(env, "Contexte llama impossible"); return 0; }
  // Annulation prise en compte au milieu d'un calcul (sinon seulement entre deux blocs ou jetons).
  llama_set_abort_callback(h->ctx, [](void *d) { return ((Handle *)d)->cancel.load(); }, h);
  h->sampler = llama_sampler_chain_init(llama_sampler_chain_default_params());
  if (temperature <= 0) {
    llama_sampler_chain_add(h->sampler, llama_sampler_init_greedy());
  } else {
    llama_sampler_chain_add(h->sampler, llama_sampler_init_top_k(40));  // avant la pénalité (lente sur tout le vocabulaire)
    llama_sampler_chain_add(h->sampler, llama_sampler_init_penalties(llama_vocab_n_tokens(llama_model_get_vocab(h->model)), 256, 1.05f, 0.0f, 0.0f));
    llama_sampler_chain_add(h->sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(h->sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(h->sampler, llama_sampler_init_dist(1234));
  }
  return (jlong)h;
}

JNIEXPORT void JNICALL Java_com_didyme_verbatim_engine_Llm_nativeFree(JNIEnv *, jclass, jlong handle) {
  auto *h = (Handle *)handle;
  if (!h) return;
  llama_sampler_free(h->sampler);
  llama_free(h->ctx);
  llama_model_free(h->model);
  delete h;
}

JNIEXPORT void JNICALL Java_com_didyme_verbatim_engine_Llm_nativeCancel(JNIEnv *, jclass, jlong handle) {
  ((Handle *)handle)->cancel = true;
}

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text) {
  int n = -llama_tokenize(vocab, text.c_str(), (int32_t)text.size(), nullptr, 0, true, true);
  std::vector<llama_token> toks(n);
  llama_tokenize(vocab, text.c_str(), (int32_t)text.size(), toks.data(), n, true, true);
  return toks;
}

JNIEXPORT jint JNICALL Java_com_didyme_verbatim_engine_Llm_nativeCountTokens(JNIEnv *env, jclass, jlong handle, jstring text) {
  auto *h = (Handle *)handle;
  return (jint)tokenize(llama_model_get_vocab(h->model), str(env, text)).size();
}

JNIEXPORT jint JNICALL Java_com_didyme_verbatim_engine_Llm_nativeContext(JNIEnv *, jclass, jlong handle) {
  return (jint)llama_n_ctx(((Handle *)handle)->ctx);
}

JNIEXPORT jdoubleArray JNICALL Java_com_didyme_verbatim_engine_Llm_nativeStats(JNIEnv *env, jclass, jlong handle) {
  jdoubleArray a = env->NewDoubleArray(4);
  env->SetDoubleArrayRegion(a, 0, 4, ((Handle *)handle)->stats);
  return a;
}

/**
 * Complète [prompt] (jetons spéciaux interprétés et restitués) jusqu'à une fin de tour ou [maxTokens].
 * [listener] (facultatif) : onPrompt(lus, total) entre deux blocs du préremplissage, onPiece(octets) à chaque jeton.
 */
JNIEXPORT jbyteArray JNICALL Java_com_didyme_verbatim_engine_Llm_nativeComplete(JNIEnv *env, jclass, jlong handle, jstring jprompt, jint maxTokens, jobject listener) {
  auto *h = (Handle *)handle;
  h->cancel = false;
  for (double &v : h->stats) v = 0;
  jmethodID onPrompt = nullptr, onPiece = nullptr;
  if (listener) {
    jclass c = env->GetObjectClass(listener);
    onPrompt = env->GetMethodID(c, "onPrompt", "(II)V");
    onPiece = env->GetMethodID(c, "onPiece", "([B)V");
  }
  const llama_vocab *vocab = llama_model_get_vocab(h->model);
  std::vector<llama_token> toks = tokenize(vocab, str(env, jprompt));
  int n = (int)toks.size();
  if (n + maxTokens > (int)llama_n_ctx(h->ctx)) { fail(env, "Texte trop long pour le contexte"); return nullptr; }

  llama_memory_clear(llama_get_memory(h->ctx), true);
  llama_sampler_reset(h->sampler);
  // Préremplissage par blocs : progression visible et annulable sur les longs textes.
  const int step = 256;
  double t0 = now_ms();
  for (int i = 0; i < n && !h->cancel; i += step) {
    int k = std::min(step, n - i);
    if (llama_decode(h->ctx, llama_batch_get_one(toks.data() + i, k)) != 0) {
      if (h->cancel) break;
      fail(env, "llama_decode (prompt)"); return nullptr;
    }
    if (onPrompt) { env->CallVoidMethod(listener, onPrompt, i + k, n); if (env->ExceptionCheck()) return nullptr; }
  }
  h->stats[0] = n; h->stats[1] = now_ms() - t0;

  std::string out;
  char piece[256];
  double t1 = now_ms();
  int generated = 0;
  for (int i = 0; i < maxTokens && !h->cancel; ++i) {
    llama_token t = llama_sampler_sample(h->sampler, h->ctx, -1);
    if (llama_vocab_is_eog(vocab, t)) break;
    int len = llama_token_to_piece(vocab, t, piece, sizeof piece, 0, true);
    if (len > 0) {
      out.append(piece, len);
      if (onPiece) { jbyteArray b = bytes(env, std::string(piece, len)); env->CallVoidMethod(listener, onPiece, b); env->DeleteLocalRef(b); if (env->ExceptionCheck()) return nullptr; }
    }
    ++generated;
    if (llama_decode(h->ctx, llama_batch_get_one(&t, 1)) != 0) {
      if (h->cancel) break;
      fail(env, "llama_decode"); return nullptr;
    }
  }
  h->stats[2] = generated; h->stats[3] = now_ms() - t1;
  return bytes(env, out);
}
}
