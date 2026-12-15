#include "speech_engine.h"
#include "whisper.h"

#include <algorithm>
#include <chrono>
#include <cmath>

struct SpeechEngine {
    whisper_context *ctx = nullptr;
    whisper_state *detectState = nullptr;
};

namespace {

using Clock = std::chrono::steady_clock;

int msSince(Clock::time_point t) {
    return (int) std::chrono::duration_cast<std::chrono::milliseconds>(Clock::now() - t).count();
}

// Encoder positions: 1500 for 30 s, i.e. 50 per second; a margin, multiples of 64, at least 256
int sizedContext(int n) {
    const float seconds = n / 16000.0f;
    int ctx = ((int) (seconds * 50.0f) / 64 + 2) * 64;
    return std::min(1500, std::max(256, ctx));
}

whisper_full_params baseParams(int threads, const char *language, int n, int audioCtx) {
    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.n_threads = threads;
    p.language = language;
    p.detect_language = false;
    p.translate = false;
    p.no_context = true;        // each piece on its own
    p.no_timestamps = true;
    p.print_progress = false;
    p.print_realtime = false;
    p.print_special = false;
    p.print_timestamps = false;
    p.suppress_blank = true;
    p.suppress_nst = true;      // no "[music]" tokens
    p.temperature_inc = 0.0f;   // one attempt: fallbacks once took 35 s
    p.max_tokens = 16 + (int) (n / 16000.0f * 12.0f); // speech has at most ~12 tokens a second
    p.audio_ctx = audioCtx;
    return p;
}

LanguageResult transcribeAs(whisper_context *ctx, const float *samples, int n,
                            const std::string &language, const SpeechOptions &o) {
    LanguageResult r;
    r.language = language;
    const auto start = Clock::now();
    whisper_full_params p = baseParams(o.threads, language.c_str(), n, o.sizedAudioContext ? sizedContext(n) : 0);
    if (whisper_full(ctx, p, samples, n) != 0) return r;

    const whisper_token eot = whisper_token_eot(ctx);
    double logSum = 0, pSum = 0;
    const int segments = whisper_full_n_segments(ctx);
    for (int i = 0; i < segments; i++) {
        r.text += whisper_full_get_segment_text(ctx, i);
        r.noSpeech = std::max(r.noSpeech, whisper_full_get_segment_no_speech_prob(ctx, i));
        const int tokens = whisper_full_n_tokens(ctx, i);
        for (int j = 0; j < tokens; j++) {
            const whisper_token_data t = whisper_full_get_token_data(ctx, i, j);
            if (t.id >= eot) continue; // special tokens, not text
            logSum += t.plog;
            pSum += t.p;
            r.tokens++;
        }
    }
    if (r.tokens > 0) {
        r.meanLogProb = (float) (logSum / r.tokens);
        r.meanProb = (float) (pSum / r.tokens);
    }
    r.ms = msSince(start);
    return r;
}

} // namespace

SpeechEngine *speechEngineCreate(whisper_context *ctx, int detectAudioCtx, int threads) {
    if (ctx == nullptr) return nullptr;
    auto *e = new SpeechEngine();
    e->ctx = ctx;
    e->detectState = whisper_init_state(ctx);
    if (e->detectState != nullptr && detectAudioCtx > 0) {
        // The only way to set a state's window is a transcription with that window:
        // run one on a second of silence, in a fixed language (no detection).
        // (Under ~0.1 s, whisper.cpp returns before setting the window.)
        std::vector<float> silence(16000, 0.0f);
        whisper_full_params p = baseParams(threads, "en", (int) silence.size(), detectAudioCtx);
        p.max_tokens = 1;
        whisper_full_with_state(ctx, e->detectState, p, silence.data(), (int) silence.size());
    }
    return e;
}

void speechEngineFree(SpeechEngine *engine) {
    if (engine == nullptr) return;
    if (engine->detectState != nullptr) whisper_free_state(engine->detectState);
    delete engine;
}

SpeechResult hearSpeech(SpeechEngine *engine, const float *samples, int n,
                        const std::vector<std::string> &languages, const SpeechOptions &options) {
    SpeechResult result;
    const auto start = Clock::now();
    if (engine == nullptr || n <= 0 || languages.empty()) return result;
    whisper_context *ctx = engine->ctx;

    // Detector scores, compared among the candidates only (nothing to compare with one candidate)
    if (engine->detectState != nullptr && languages.size() > 1) {
        const auto t = Clock::now();
        std::vector<float> probs(whisper_lang_max_id() + 1, 0.0f);
        if (whisper_pcm_to_mel_with_state(ctx, engine->detectState, samples, n, options.threads) == 0 &&
            whisper_lang_auto_detect_with_state(ctx, engine->detectState, 0, options.threads, probs.data()) >= 0) {
            float sum = 0;
            for (const auto &l : languages) sum += probs[std::max(0, whisper_lang_id(l.c_str()))];
            for (const auto &l : languages) {
                result.detector.push_back(sum > 0 ? probs[std::max(0, whisper_lang_id(l.c_str()))] / sum : 0);
            }
        }
        result.detectorMs = msSince(t);
    }

    if (options.choice == LanguageChoice::DETECTOR) {
        // Highest detector score; the teacher's language (first) if the detector failed
        int top = 0; // also when there is only one candidate
        for (int i = 1; i < (int) result.detector.size(); i++) if (result.detector[i] > result.detector[top]) top = i;
        // A preferred language stays unless the detector is clearly sure of another
        for (int i = 0; i < (int) languages.size(); i++) {
            if (languages[i] == options.prefer && i != top && i < (int) result.detector.size() &&
                result.detector[top] < options.overrideScore) top = i;
        }
        result.candidates.push_back(transcribeAs(ctx, samples, n, languages[top], options));
        result.best = result.candidates[0].tokens > 0 ? 0 : -1;
    } else {
        for (const auto &language : languages) result.candidates.push_back(transcribeAs(ctx, samples, n, language, options));
        for (int i = 0; i < (int) result.candidates.size(); i++) {
            const auto &c = result.candidates[i];
            if (c.tokens == 0) continue;
            if (result.best < 0 || c.meanLogProb > result.candidates[result.best].meanLogProb) result.best = i;
        }
    }
    result.ok = true;
    result.ms = msSince(start);
    return result;
}
