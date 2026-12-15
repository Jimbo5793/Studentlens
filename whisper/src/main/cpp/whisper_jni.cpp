// JNI bridge between WhisperEngine (Kotlin) and the speech engine (speech_engine.cpp),
// the same code the test bench (bench/) measures on the Mac.

#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include "whisper.h"
#include "speech_engine.h"

#define TAG "StudentLens-Whisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

namespace {
struct Handle {
    whisper_context *ctx = nullptr;
    SpeechEngine *engine = nullptr;
};
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_jim_studentlens_whisper_WhisperEngine_nativeInit(JNIEnv *env, jclass, jstring modelPath, jint detectAudioCtx, jint threads) {
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(path, params);
    env->ReleaseStringUTFChars(modelPath, path);
    if (ctx == nullptr) {
        LOGE("Could not load the model");
        return 0;
    }
    auto *h = new Handle();
    h->ctx = ctx;
    h->engine = speechEngineCreate(ctx, detectAudioCtx, threads);
    LOGI("Model loaded, detector window %d", detectAudioCtx);
    return reinterpret_cast<jlong>(h);
}

JNIEXPORT void JNICALL
Java_com_jim_studentlens_whisper_WhisperEngine_nativeFree(JNIEnv *, jclass, jlong handle) {
    auto *h = reinterpret_cast<Handle *>(handle);
    if (h == nullptr) return;
    speechEngineFree(h->engine);
    whisper_free(h->ctx);
    delete h;
}

// Returns [language, text, meanProb, meanLogProb, detector ("en=0.91,ru=0.08,…"), ms, detectorMs], or null.
JNIEXPORT jobjectArray JNICALL
Java_com_jim_studentlens_whisper_WhisperEngine_nativeHear(
        JNIEnv *env, jclass, jlong handle, jfloatArray audio, jobjectArray languages, jstring prefer, jint threads) {
    auto *h = reinterpret_cast<Handle *>(handle);
    if (h == nullptr || h->engine == nullptr) return nullptr;

    const jsize n = env->GetArrayLength(audio);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(audio, 0, n, samples.data());

    std::vector<std::string> langs;
    for (jsize i = 0; i < env->GetArrayLength(languages); i++) {
        auto code = (jstring) env->GetObjectArrayElement(languages, i);
        const char *c = env->GetStringUTFChars(code, nullptr);
        langs.emplace_back(c);
        env->ReleaseStringUTFChars(code, c);
        env->DeleteLocalRef(code);
    }

    SpeechOptions options;
    options.threads = threads;
    if (prefer != nullptr) {
        const char *p = env->GetStringUTFChars(prefer, nullptr);
        options.prefer = p;
        env->ReleaseStringUTFChars(prefer, p);
    }
    const SpeechResult r = hearSpeech(h->engine, samples.data(), n, langs, options);
    if (!r.ok) return nullptr;

    LanguageResult best;
    if (r.best >= 0) best = r.candidates[r.best];
    std::string detector;
    for (size_t i = 0; i < r.detector.size() && i < langs.size(); i++) {
        detector += (i ? "," : "") + langs[i] + "=" + std::to_string(r.detector[i]);
    }

    const std::string fields[] = {
        best.language, best.text, std::to_string(best.meanProb), std::to_string(best.meanLogProb),
        detector, std::to_string(r.ms), std::to_string(r.detectorMs),
    };
    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(7, stringClass, nullptr);
    for (int i = 0; i < 7; i++) env->SetObjectArrayElement(out, i, env->NewStringUTF(fields[i].c_str()));
    return out;
}

}  // extern "C"
