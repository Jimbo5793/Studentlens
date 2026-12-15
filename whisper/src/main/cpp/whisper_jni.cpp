// JNI bridge between WhisperEngine (Kotlin) and whisper.cpp.
//
// transcribe():
//   1. transcribes with automatic language detection, in one pass. Whisper
//      always works on a 30-second window; audio_ctx limits the work to the part
//      the speech fills (a 3-second sentence costs about a tenth), and flash
//      attention speeds up the rest. Both are whisper.cpp's standard speed-ups.
//   2. if the detected language is not one the app allows (e.g. a Russian accent
//      taken for "Ukrainian"), the most likely allowed language is chosen and
//      the audio transcribed again in it (rare),
//   3. returns language, text, the highest "no speech" probability of the
//      segments (to drop hallucinated text on noise), the language's
//      probability (-1 when it wasn't needed) and the average probability of
//      the text's tokens – low when Whisper was guessing (wrong language, noise).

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
    params.flash_attn = true;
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

// Returns [language, text, noSpeechProbability, languageProbability, tokenConfidence], or null on failure.
JNIEXPORT jobjectArray JNICALL
Java_com_jim_studentlens_whisper_WhisperEngine_nativeTranscribe(
        JNIEnv *env, jclass, jlong handle, jfloatArray audio, jobjectArray allowedLanguages, jint threads) {
    auto *ctx = reinterpret_cast<whisper_context *>(handle);
    if (ctx == nullptr) return nullptr;

    const jsize n = env->GetArrayLength(audio);
    std::vector<float> samples(n);
    env->GetFloatArrayRegion(audio, 0, n, samples.data());

    // Encoder positions: 1500 for 30 s, i.e. 50 per second; a little margin, multiples of 64
    const float seconds = n / 16000.0f;
    int audioCtx = ((int) (seconds * 50.0f) / 64 + 2) * 64;
    if (audioCtx < 256) audioCtx = 256;  // very short clips get too little context otherwise
    if (audioCtx > 1500) audioCtx = 1500;

    std::vector<std::string> allowed;
    const jsize nAllowed = env->GetArrayLength(allowedLanguages);
    for (jsize i = 0; i < nAllowed; i++) {
        auto code = (jstring) env->GetObjectArrayElement(allowedLanguages, i);
        const char *c = env->GetStringUTFChars(code, nullptr);
        allowed.emplace_back(c);
        env->ReleaseStringUTFChars(code, c);
        env->DeleteLocalRef(code);
    }

    auto run = [&](const char *lang) {
        whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.n_threads = threads;
        params.language = lang;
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
        params.audio_ctx = audioCtx;
        // Live subtitles: one fast attempt. Whisper's fallback (decode again at higher
        // "temperatures" when unsure) once took 35 s on a short noise clip.
        params.temperature_inc = 0.0f;
        // Speech has at most ~12 tokens per second; more means Whisper is looping
        params.max_tokens = 16 + (int) (seconds * 12.0f);
        return whisper_full(ctx, params, samples.data(), n);
    };

    if (run("auto") != 0) {
        LOGE("whisper_full failed");
        return nullptr;
    }
    std::string language = whisper_lang_str(whisper_full_lang_id(ctx));
    float languageProb = -1.0f;
    if (std::find(allowed.begin(), allowed.end(), language) == allowed.end()) {
        // Not an allowed language: take the most likely allowed one (the mel and the
        // reduced audio context are still set from the run above) and transcribe again
        std::vector<float> probs(whisper_lang_max_id() + 1, 0.0f);
        if (whisper_lang_auto_detect(ctx, 0, threads, probs.data()) < 0) return nullptr;
        LOGI("detected %s, not allowed; choosing among the allowed languages", language.c_str());
        for (const auto &code : allowed) {
            int id = whisper_lang_id(code.c_str());
            if (id >= 0 && probs[id] > languageProb) {
                languageProb = probs[id];
                language = code;
            }
        }
        if (run(language.c_str()) != 0) return nullptr;
    }

    std::string text;
    float noSpeech = 0.0f;
    double pSum = 0.0;
    int pCount = 0;
    const whisper_token eot = whisper_token_eot(ctx);
    const int segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < segments; i++) {
        text += whisper_full_get_segment_text(ctx, i);
        noSpeech = std::max(noSpeech, whisper_full_get_segment_no_speech_prob(ctx, i));
        const int tokens = whisper_full_n_tokens(ctx, i);
        for (int j = 0; j < tokens; j++) {
            if (whisper_full_get_token_id(ctx, i, j) >= eot) continue; // special tokens, not text
            pSum += whisper_full_get_token_p(ctx, i, j);
            pCount++;
        }
    }
    const float confidence = pCount > 0 ? (float) (pSum / pCount) : 0.0f;

    jclass stringClass = env->FindClass("java/lang/String");
    jobjectArray out = env->NewObjectArray(5, stringClass, nullptr);
    env->SetObjectArrayElement(out, 0, env->NewStringUTF(language.c_str()));
    env->SetObjectArrayElement(out, 1, env->NewStringUTF(text.c_str()));
    env->SetObjectArrayElement(out, 2, env->NewStringUTF(std::to_string(noSpeech).c_str()));
    env->SetObjectArrayElement(out, 3, env->NewStringUTF(std::to_string(languageProb).c_str()));
    env->SetObjectArrayElement(out, 4, env->NewStringUTF(std::to_string(confidence).c_str()));
    return out;
}

}  // extern "C"
