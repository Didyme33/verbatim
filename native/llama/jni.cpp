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
  // Jetons du dernier prompt de chaque séquence, encore présents dans la mémoire du contexte : un prompt qui
  // commence pareil (la consigne de TranslateGemma) n'en fait relire que la fin. Vide si [slots] vaut 1.
  std::vector<std::vector<llama_token>> kept;
};

// Suivi du chargement : appelé par llama.cpp sur le thread qui charge ; faux l'interrompt.
struct Loading { JNIEnv *env; jobject listener; jmethodID method; int last = -1; };
bool on_load(float p, void *d) {
  auto *l = (Loading *)d;
  int percent = (int)(p * 100);
  if (percent == l->last) return true;
  l->last = percent;
  bool go = l->env->CallBooleanMethod(l->listener, l->method, percent);
  return go && !l->env->ExceptionCheck();
}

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

/**
 * [temperature] 0 = glouton (traduction) ; sinon pénalité de répétition + top-k/top-p + tirage à graine fixe.
 * [slots] : nombre de prompts gardés en mémoire (1 = aucun). [listener] (facultatif) : onLoad(pour cent), faux interrompt.
 */
JNIEXPORT jlong JNICALL Java_com_didyme_verbatim_engine_Llm_nativeLoad(JNIEnv *env, jclass, jstring path, jint nCtx, jint nThreads, jfloat temperature, jint slots, jobject listener) {
  static bool init = false;
  if (!init) { llama_backend_init(); init = true; }
  auto *h = new Handle();
  auto mp = llama_model_default_params();
  Loading loading{env, listener, nullptr};
  if (listener) {
    loading.method = env->GetMethodID(env->GetObjectClass(listener), "onLoad", "(I)Z");
    mp.progress_callback = on_load; mp.progress_callback_user_data = &loading;
  }
  h->model = llama_model_load_from_file(str(env, path).c_str(), mp);
  if (!h->model) { delete h; if (!env->ExceptionCheck()) fail(env, "Chargement du modèle impossible"); return 0; }
  auto cp = llama_context_default_params();
  cp.n_ctx = nCtx; cp.n_batch = std::min(512, (int)nCtx); cp.n_threads = nThreads; cp.n_threads_batch = nThreads;
  if (slots > 1) {
    // Une mémoire commune à toutes les séquences ; la fenêtre glissante de Gemma est gardée entière, sinon
    // on ne peut pas revenir au début d'un prompt.
    cp.n_seq_max = slots; cp.kv_unified = true; cp.swa_full = true;
    h->kept.resize(slots);
  }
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
 * [slot] : séquence où garder le prompt pour le prochain appel, ou -1 (tout est relu, rien n'est gardé).
 */
JNIEXPORT jbyteArray JNICALL Java_com_didyme_verbatim_engine_Llm_nativeComplete(JNIEnv *env, jclass, jlong handle, jstring jprompt, jint maxTokens, jobject listener, jint slot) {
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

  llama_memory_t mem = llama_get_memory(h->ctx);
  const bool keep = slot >= 0 && slot < (int)h->kept.size();
  const llama_seq_id seq = keep ? slot : 0;
  int from = 0;  // jetons déjà en mémoire
  if (keep) {
    // Les autres séquences laissent la place si elle manque.
    int others = 0;
    for (int i = 0; i < (int)h->kept.size(); ++i) if (i != slot) others += (int)h->kept[i].size();
    if (others + n + maxTokens > (int)llama_n_ctx(h->ctx))
      for (int i = 0; i < (int)h->kept.size(); ++i) if (i != slot) { llama_memory_seq_rm(mem, i, -1, -1); h->kept[i].clear(); }
    // Le dernier jeton est toujours relu : c'est lui qui donne le premier mot.
    auto &old = h->kept[slot];
    while (from < (int)old.size() && from < n - 1 && old[from] == toks[from]) ++from;
    if (from > 0 && (llama_memory_seq_pos_min(mem, seq) != 0 || !llama_memory_seq_rm(mem, seq, from, -1))) from = 0;
    if (from == 0) llama_memory_seq_rm(mem, seq, -1, -1);
    old.clear();  // tant que l'appel n'est pas allé au bout, rien n'est sûr
  } else {
    llama_memory_clear(mem, true);
    for (auto &k : h->kept) k.clear();
  }
  // Un bloc de jetons à la suite, dans la séquence choisie ; seul le dernier donne un résultat.
  llama_batch batch = llama_batch_init(256, 0, 1);
  struct Free { llama_batch &b; ~Free() { llama_batch_free(b); } } free_batch{batch};
  auto decode = [&](const llama_token *t, int k, int pos) {
    batch.n_tokens = k;
    for (int i = 0; i < k; ++i) {
      batch.token[i] = t[i]; batch.pos[i] = pos + i;
      batch.n_seq_id[i] = 1; batch.seq_id[i][0] = seq; batch.logits[i] = i == k - 1;
    }
    return llama_decode(h->ctx, batch);
  };
  llama_sampler_reset(h->sampler);
  // Préremplissage par blocs : progression visible et annulable sur les longs textes.
  const int step = 256;
  double t0 = now_ms();
  for (int i = from; i < n && !h->cancel; i += step) {
    int k = std::min(step, n - i);
    if (decode(toks.data() + i, k, i) != 0) {
      if (h->cancel) break;
      fail(env, "llama_decode (prompt)"); return nullptr;
    }
    if (onPrompt) { env->CallVoidMethod(listener, onPrompt, i + k, n); if (env->ExceptionCheck()) return nullptr; }
  }
  h->stats[0] = n - from; h->stats[1] = now_ms() - t0;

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
    if (decode(&t, 1, n + generated - 1) != 0) {
      if (h->cancel) break;
      fail(env, "llama_decode"); return nullptr;
    }
  }
  // Le prompt reste, la réponse s'en va ; après une annulation, on ne sait plus ce que contient la mémoire.
  if (keep) {
    if (!h->cancel && llama_memory_seq_rm(mem, seq, n, -1)) h->kept[slot] = toks;
    else llama_memory_seq_rm(mem, seq, -1, -1);
  }
  h->stats[2] = generated; h->stats[3] = now_ms() - t1;
  return bytes(env, out);
}
}
