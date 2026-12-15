// JNI bridge between WhisperEngine (Kotlin) and whisper.cpp.
//
// transcribe():
//   1. computes the log-mel spectrogram of the audio,
//   2. lets Whisper estimate the spoken language, but only chooses among the
//      languages the app allows (e.g. English, Russian, Chinese) – this avoids
//      Whisper deciding a Russian accent is "Ukrainian" or similar,
//   3. transcribes in that language (no translation – that is done afterwards),
//   4. returns language, text, the highest "no speech" probability of the
//      segments (to drop hallucinated text on noise) and the language's probability.

#include <jni.h>
#include <android/log.h>
#include <string>
#include <vector>
#include <algorithm>
#include "whisper.h"

#define TAG "StudentLens-Whisper"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_jim_studentlens_whisper_WhisperEngine_nativeInit(JNIEnv *env, jclass, jstring modelPath) {
    const char *path = env->GetStringUTFChars(modelPath, nullptr);
    whisper_context_params params = whisper_context_default_params();
    params.use_gpu = false;
    whisper_context *ctx = whisper_init_from_file_with_params(path, params);
    if (ctx == nullptr) LOGE("Could not load model %s", path);
    else LOGI("Loaded model %s", path);
    env->ReleaseStringUTFChars(modelPath, path);
    return reinterpret_cast<jlong>(ctx);
}

JNIEXPORT void JNICALL
Java_com_jim_studentlens_whisper_WhisperEngine_nativeFree(JNIEnv *, jclass, jlong handle) {
    if (handle != 0) whisper_free(reinterpret_cast<whisper_context *>(handle));
}

// Returns [language, text, noSpeechProbability, languageProbability], or null on failure.
JNIEXPORT jobjectArray JNICALL
Java_com_jim_studentlens_whisper_WhisperEngine_nativeTranscribe(
        JNIEnv *env, jclass, jlong handle, jfloatArray audio, jobjectArray allowedLanguages, jint threads) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (ctx == nullptr) return nullptr;

    const jsize n = env->GetArrayLength(audio);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(audio, 0, n, samples.data());

    // Language: the most likely of the allowed ones
    if (whisper_pcm_to_mel(ctx, samples.data(), n, threads) != 0) {
        LOGE("pcm_to_mel failed");
        return nullptr;
    }
    std::vector<float> probs(whisper_lang_max_id() + 1, 0.0f);
    if (whisper_lang_auto_detect(ctx, 0, threads, probs.data()) < 0) {
        LOGE("language detection failed");
        return nullptr;
    }
    std::string language = "en";
    float languageProb = -1.0f;
    const jsize nAllowed = env->GetArrayLength(allowedLanguages);
    for (jsize i = 0; i < nAllowed; i++) {
        auto code = (jstring) env->GetObjectArrayElement(allowedLanguages, i);
        const char *c = env->GetStringUTFChars(code, nullptr);
        int id = whisper_lang_id(c);
        if (id >= 0 && probs[id] > languageProb) {
            languageProb = probs[id];
            language = c;
        }
        env->ReleaseStringUTFChars(code, c);
        env->DeleteLocalRef(code);
    }

    whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads;
    params.language = language.c_str();
    params.detect_language = false;
    params.translate = false;
    params.no_context = true;       // each sentence on its own: no carry-over of earlier (possibly wrong) text
    params.no_timestamps = true;
    params.single_segment = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_special = false;
    params.print_timestamps = false;
    params.suppress_blank = true;
    params.suppress_nst = true;     // no "[music]" or "(applause)" tokens

    if (whisper_full(ctx, params, samples.data(), n) != 0) {
        LOGE("whisper_full failed");
        return nullptr;
    }

    std::string text;
    float noSpeech = 0.0f;
    const int segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < segments; i++) {
        text += whisper_full_get_segment_text(ctx, i);
        noSpeech = std::max(noSpeech, whisper_full_get_segment_no_speech_prob(ctx, i));
    }

    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(4, stringClass, nullptr);
    env->SetObjectArrayElement(out, 0, env->NewStringUTF(language.c_str()));
    env->SetObjectArrayElement(out, 1, env->NewStringUTF(text.c_str()));
    env->SetObjectArrayElement(out, 2, env->NewStringUTF(std::to_string(noSpeech).c_str()));
    env->SetObjectArrayElement(out, 3, env->NewStringUTF(std::to_string(languageProb).c_str()));
    return out;
}

}  // extern "C"
