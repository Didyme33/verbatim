// Pont JNI minimal vers Bergamot : un service bloquant, des modèles chargés depuis une config YAML,
// traduction directe ou par pivot (X→EN→Y). Les appels sont synchrones : à faire hors du thread UI.
#include <jni.h>
#include <android/log.h>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include "translator/parser.h"
#include "translator/response_options.h"
#include "translator/service.h"
#include "translator/translation_model.h"

using namespace marian::bergamot;

namespace {
struct Model { std::shared_ptr<TranslationModel> ptr; };

// UN seul service par processus : chaque BlockingService enregistre ses journaux spdlog sous les mêmes
// noms, et un second enregistrement se bloque (exception levée sous le verrou du registre).
// Le service n'est pas thread-safe : toutes les traductions passent par ce verrou.
std::mutex gLock;
BlockingService *gService = nullptr;

std::string str(JNIEnv *env, jstring s) {
  const char *c = env->GetStringUTFChars(s, nullptr);
  std::string out(c);
  env->ReleaseStringUTFChars(s, c);
  return out;
}

std::vector<std::string> strings(JNIEnv *env, jobjectArray arr) {
  std::vector<std::string> out;
  jsize n = env->GetArrayLength(arr);
  for (jsize i = 0; i < n; ++i) {
    auto s = (jstring)env->GetObjectArrayElement(arr, i);
    out.push_back(str(env, s));
    env->DeleteLocalRef(s);
  }
  return out;
}

jobjectArray toJava(JNIEnv *env, const std::vector<Response> &rs) {
  jobjectArray out = env->NewObjectArray((jsize)rs.size(), env->FindClass("java/lang/String"), nullptr);
  for (size_t i = 0; i < rs.size(); ++i) {
    jstring s = env->NewStringUTF(rs[i].target.text.c_str());
    env->SetObjectArrayElement(out, (jsize)i, s);
    env->DeleteLocalRef(s);
  }
  return out;
}

void rethrow(JNIEnv *env, const std::exception &e) {
  __android_log_print(ANDROID_LOG_ERROR, "Bergamot", "%s", e.what());
  env->ThrowNew(env->FindClass("java/lang/RuntimeException"), e.what());
}
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_didyme_verbatim_engine_Bergamot_nativeService(JNIEnv *, jclass, jint cacheSize) {
  std::lock_guard<std::mutex> g(gLock);
  if (!gService) {
    BlockingService::Config config;
    config.cacheSize = (size_t)cacheSize;
    config.logger.level = "off";
    gService = new BlockingService(config);
  }
  return (jlong)gService;
}

JNIEXPORT jlong JNICALL Java_com_didyme_verbatim_engine_Bergamot_nativeLoad(JNIEnv *env, jclass, jstring yaml) {
  try {
    auto options = parseOptionsFromString(str(env, yaml), /*validate=*/false);
    return (jlong) new Model{std::make_shared<TranslationModel>(options)};
  } catch (const std::exception &e) { rethrow(env, e); return 0; }
}

JNIEXPORT void JNICALL Java_com_didyme_verbatim_engine_Bergamot_nativeFree(JNIEnv *, jclass, jlong model) {
  delete (Model *)model;
}

JNIEXPORT jobjectArray JNICALL Java_com_didyme_verbatim_engine_Bergamot_nativeTranslate(
    JNIEnv *env, jclass, jlong service, jlong model, jobjectArray texts) {
  try {
    auto src = strings(env, texts);
    std::vector<ResponseOptions> opts(src.size());
    std::lock_guard<std::mutex> g(gLock);
    return toJava(env, ((BlockingService *)service)->translateMultiple(((Model *)model)->ptr, std::move(src), opts));
  } catch (const std::exception &e) { rethrow(env, e); return nullptr; }
}

JNIEXPORT jobjectArray JNICALL Java_com_didyme_verbatim_engine_Bergamot_nativePivot(
    JNIEnv *env, jclass, jlong service, jlong first, jlong second, jobjectArray texts) {
  try {
    auto src = strings(env, texts);
    std::vector<ResponseOptions> opts(src.size());
    std::lock_guard<std::mutex> g(gLock);
    return toJava(env, ((BlockingService *)service)->pivotMultiple(((Model *)first)->ptr, ((Model *)second)->ptr,
                                                                   std::move(src), opts));
  } catch (const std::exception &e) { rethrow(env, e); return nullptr; }
}
}
