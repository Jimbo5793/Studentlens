// Hearing one piece of speech: which of the candidate languages it is, and what was said.
//
// Shared by the app (whisper_jni.cpp) and the test bench on the Mac (bench/bench.cpp),
// so the bench measures exactly the code that runs on the phone.
//
// How the language is chosen (measured on the bench, see bench/RESULTS.md):
//   Whisper's language detector scores all 99 languages it knows; only the
//   candidates (e.g. English, Russian, Chinese) are compared with each other.
//   Judging the raw score instead (as the first version did) failed: real
//   Russian got 0.02-0.19 because the rest went to related languages.
//   The detector runs on its own Whisper state with a fixed window size:
//   whisper.cpp detects the language before applying a new window size, so on
//   a shared state the detector would silently use the previous piece's size.
#pragma once

#include <string>
#include <vector>

struct whisper_context;
struct whisper_state;

enum class LanguageChoice {
    DETECTOR,        // detector, ranked among the candidates; then one transcription (the app)
    DECODE_COMPARE,  // transcribe as every candidate, most probable transcript wins (bench only)
};

struct SpeechOptions {
    int threads = 4;
    LanguageChoice choice = LanguageChoice::DETECTOR;
    // Limit the transcription's 30 s window to the length of the speech (faster)
    bool sizedAudioContext = true;
    // Preferred language (e.g. that of the sentence this piece continues): kept unless
    // the detector gives another candidate at least [overrideScore]. Empty = none.
    std::string prefer;
    float overrideScore = 0.8f;
};

struct LanguageResult {
    std::string language;    // Whisper code, e.g. "ru"
    std::string text;
    float meanLogProb = -99; // average log probability of the text's tokens; higher = more sure
    float meanProb = 0;      // average probability of the text's tokens (0..1)
    float noSpeech = 0;      // Whisper's estimate that there was no speech (0..1)
    int tokens = 0;
    int ms = 0;
};

struct SpeechResult {
    bool ok = false;
    std::vector<LanguageResult> candidates; // transcriptions made (one, or one per language)
    int best = -1;                          // index into candidates
    std::vector<float> detector;            // detector score per candidate language, summing to 1
    int detectorMs = 0;
    int ms = 0;                             // total time
};

struct SpeechEngine;

// [detectAudioCtx]: the detector's window (0 = Whisper's full 30 s; 1500 positions = 30 s).
SpeechEngine *speechEngineCreate(whisper_context *ctx, int detectAudioCtx, int threads);
void speechEngineFree(SpeechEngine *engine);

// [languages]: candidate Whisper codes, the teacher's own language first (it wins ties).
SpeechResult hearSpeech(SpeechEngine *engine, const float *samples, int n,
                        const std::vector<std::string> &languages, const SpeechOptions &options);
