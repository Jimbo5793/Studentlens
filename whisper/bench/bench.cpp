// Test bench: runs the app's hearing step (speech_engine.cpp) on recorded clips
// and scores how often each way of choosing the language is right.
//
//   bench <model.bin> <clips dir> [en,ru,zh] [threads]
//
// Clip names say what is in them: "ru_anna_01.wav" is Russian, "en_…" English,
// "zh_…" Chinese, "noise_…" no speech (nothing should be shown).
// Clips: 16 kHz, mono, 16-bit WAV.
//
// Ways of choosing compared:
//   A decode+compare: transcribe as each language, most probable transcript wins (the app's method)
//   B detector:       Whisper's language detector, ranked among the candidates only
//   C combined:       A's log probability plus B's log score
#include "speech_engine.h"
#include "whisper.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <map>
#include <sstream>
#include <string>
#include <vector>

namespace fs = std::filesystem;

static bool readWav(const std::string &path, std::vector<float> &out) {
    std::ifstream f(path, std::ios::binary);
    if (!f) return false;
    char riff[12];
    f.read(riff, 12);
    if (std::strncmp(riff, "RIFF", 4) != 0 || std::strncmp(riff + 8, "WAVE", 4) != 0) return false;
    int channels = 0, rate = 0, bits = 0;
    while (f) {
        char id[4];
        uint32_t size = 0;
        f.read(id, 4);
        f.read(reinterpret_cast<char *>(&size), 4);
        if (!f) break;
        if (std::strncmp(id, "fmt ", 4) == 0) {
            std::vector<char> fmt(size);
            f.read(fmt.data(), size);
            channels = *reinterpret_cast<uint16_t *>(&fmt[2]);
            rate = *reinterpret_cast<uint32_t *>(&fmt[4]);
            bits = *reinterpret_cast<uint16_t *>(&fmt[14]);
        } else if (std::strncmp(id, "data", 4) == 0) {
            if (channels != 1 || rate != 16000 || bits != 16) {
                std::fprintf(stderr, "%s: need 16 kHz mono 16-bit (got %d Hz, %d ch, %d bit)\n", path.c_str(), rate, channels, bits);
                return false;
            }
            std::vector<int16_t> pcm(size / 2);
            f.read(reinterpret_cast<char *>(pcm.data()), size);
            out.resize(pcm.size());
            for (size_t i = 0; i < pcm.size(); i++) out[i] = pcm[i] / 32768.0f;
            return true;
        } else {
            f.seekg(size + (size & 1), std::ios::cur);
        }
    }
    return false;
}

static std::vector<std::string> split(const std::string &s, char sep) {
    std::vector<std::string> out;
    std::stringstream ss(s);
    std::string item;
    while (std::getline(ss, item, sep)) if (!item.empty()) out.push_back(item);
    return out;
}

static float percentile(std::vector<float> v, double q) {
    if (v.empty()) return NAN;
    std::sort(v.begin(), v.end());
    return v[(size_t) std::min<double>(v.size() - 1, q * (v.size() - 1) + 0.5)];
}

int main(int argc, char **argv) {
    if (argc < 3) {
        std::fprintf(stderr, "usage: bench <model.bin> <clips dir> [en,ru,zh] [threads] [detector window, 0 = 30 s] [compare]\n");
        return 1;
    }
    const std::string model = argv[1];
    const std::string dir = argv[2];
    const std::string langArg = argc > 3 ? argv[3] : "en,ru,zh";
    const auto languages = split(langArg, ',');
    SpeechOptions options;
    options.threads = argc > 4 ? std::atoi(argv[4]) : 4;
    const int detectCtx = argc > 5 ? std::atoi(argv[5]) : 0;
    if (argc > 6 && std::string(argv[6]) == "compare") options.choice = LanguageChoice::DECODE_COMPARE;

    whisper_log_set([](enum ggml_log_level, const char *, void *) {}, nullptr);
    whisper_context_params cp = whisper_context_default_params();
    cp.use_gpu = false;
    cp.flash_attn = true;
    whisper_context *ctx = whisper_init_from_file_with_params(model.c_str(), cp);
    if (!ctx) {
        std::fprintf(stderr, "could not load %s\n", model.c_str());
        return 1;
    }
    SpeechEngine *engine = speechEngineCreate(ctx, detectCtx, options.threads);

    std::vector<fs::path> clips;
    for (const auto &e : fs::directory_iterator(dir)) if (e.path().extension() == ".wav") clips.push_back(e.path());
    std::sort(clips.begin(), clips.end());

    int speechClips = 0, right = 0, speechMs = 0, totalMs = 0, detectMs = 0;
    std::map<std::string, std::map<std::string, int>> confusion; // expected -> chosen
    std::vector<float> speechProb, noiseProb, speechNoSpeech, noiseNoSpeech, rightMargin, wrongMargin;
    std::vector<std::string> mistakes;

    for (const auto &path : clips) {
        const std::string name = path.filename().string();
        const std::string want = name.substr(0, name.find('_'));
        std::vector<float> audio;
        if (!readWav(path.string(), audio)) continue;

        const SpeechResult r = hearSpeech(engine, audio.data(), (int) audio.size(), languages, options);
        if (!r.ok) continue;
        speechMs += (int) (audio.size() / 16);
        totalMs += r.ms;
        detectMs += r.detectorMs;

        const LanguageResult *best = r.best >= 0 ? &r.candidates[r.best] : nullptr;
        const std::string got = best ? best->language : "-";
        confusion[want][got]++;

        // Detector margin: top score minus the next
        std::vector<float> d = r.detector;
        std::sort(d.begin(), d.end(), std::greater<>());
        const float margin = d.size() > 1 ? d[0] - d[1] : 1;

        if (want == "noise") {
            noiseProb.push_back(best ? best->meanProb : 0);
            noiseNoSpeech.push_back(best ? best->noSpeech : 1);
        } else {
            speechClips++;
            speechProb.push_back(best ? best->meanProb : 0);
            speechNoSpeech.push_back(best ? best->noSpeech : 1);
            if (got == want) {
                right++;
                rightMargin.push_back(margin);
            } else {
                wrongMargin.push_back(margin);
                char buf[256];
                std::snprintf(buf, sizeof buf, "  %-28s want %s got %s (detector margin %.2f): %s", name.c_str(), want.c_str(),
                              got.c_str(), margin, best ? best->text.substr(0, 60).c_str() : "");
                mistakes.push_back(buf);
            }
        }
        std::printf("%-28s want %-5s got %-3s %5d ms  words %.2f  no-speech %.2f  margin %.2f  %s\n", name.c_str(), want.c_str(),
                    got.c_str(), r.ms, best ? best->meanProb : 0, best ? best->noSpeech : 0, margin,
                    best ? best->text.substr(0, 60).c_str() : "");
    }

    std::printf("\n=== %s, %s, detector window %d (%s), %s ===\n", fs::path(model).filename().c_str(), langArg.c_str(), detectCtx,
                detectCtx == 0 ? "30 s" : (std::to_string(detectCtx / 50) + " s").c_str(),
                options.choice == LanguageChoice::DETECTOR ? "detector" : "decode+compare");
    if (speechClips > 0) std::printf("language right: %d/%d (%.1f%%)\n", right, speechClips, 100.0 * right / speechClips);
    std::printf("time on this computer: %.2f s per second of speech (detector %.0f%% of it)\n",
                speechMs > 0 ? (double) totalMs / speechMs : 0.0, totalMs > 0 ? 100.0 * detectMs / totalMs : 0.0);
    std::printf("word confidence, speech: lowest %.2f, 5%% %.2f, median %.2f | noise: highest %.2f\n",
                percentile(speechProb, 0), percentile(speechProb, 0.05), percentile(speechProb, 0.5),
                percentile(noiseProb, 1));
    std::printf("no-speech, speech: highest %.2f, 95%% %.2f | noise: lowest %.2f\n",
                percentile(speechNoSpeech, 1), percentile(speechNoSpeech, 0.95), percentile(noiseNoSpeech, 0));
    std::printf("detector margin when right: lowest %.2f, 5%% %.2f | when wrong: highest %.2f\n",
                percentile(rightMargin, 0), percentile(rightMargin, 0.05), percentile(wrongMargin, 1));
    std::printf("chosen:\n");
    for (const auto &[want, row] : confusion) {
        std::printf("  %-6s ->", want.c_str());
        for (const auto &[got, n] : row) std::printf(" %s:%d", got.c_str(), n);
        std::printf("\n");
    }
    if (!mistakes.empty()) {
        std::printf("mistakes:\n");
        for (const auto &m : mistakes) std::printf("%s\n", m.c_str());
    }
    speechEngineFree(engine);
    whisper_free(ctx);
    return 0;
}
