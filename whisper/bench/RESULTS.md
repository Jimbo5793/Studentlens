# Speech bench – results

The bench runs the app's hearing step (`../src/main/cpp/speech_engine.cpp`, the same
code the phone runs) on recorded clips and scores it. Run: `./run.sh [base|small] [en,ru,zh] [detector window] [compare]`.

## 15 December 2026 – Mac voices (142 clips)

Clips from `make_voice_clips.py`: Mac voices (English ×4, Russian ×1, Chinese ×2),
each sentence clean, with room noise (10 dB), quiet (15 % volume) and over chatter
in another language; 4 noise-only clips. Includes one-word clips ("Okay", "Да", "谢谢").

### How to choose the language

| Method (base model, en/ru/zh) | Right |
|---|---|
| Transcribe as each language, most probable transcript wins | 120/138 (87 %) – forcing English on Russian often yields a confident *translation* |
| Whisper's detector, ranked among the 3 candidates only | 134–137/138 (97–99 %) |

The first app version judged the detector's raw score (all 99 languages): real
Russian got 0.02–0.19 because the rest went to related languages, and was hidden.
Ranking among the candidates only fixes that. **Chosen: detector, ranked among candidates.**

### Detector window (base model)

whisper.cpp detects the language before it applies a new window size, so the
detector gets its own Whisper state with a fixed window.

| Window | Right | Time (Mac, per s of speech) |
|---|---|---|
| 30 s (full) | 134/138 (97.1 %) | 0.18 s |
| 15 s | 136/138 (98.6 %) | 0.10 s |
| **10 s** | **137/138 (99.3 %)** | **0.07 s** |
| 5 s | 136/138 (98.6 %) | 0.06 s |

**Chosen: 10 s.** Remaining mistake: a quiet one-word "Okay" taken for Chinese.

### Models (10 s window)

| Model | Right | Time (Mac) | Word confidence: speech lowest / noise highest |
|---|---|---|---|
| base (fast) | 137/138 (99.3 %) | 0.07 s | 0.15 (Russian under loud chatter), else ≥ 0.30 / 0.21 |
| small (accurate) | 138/138 (100 %) | 0.29 s | 0.38 / 0.06 |

**Noise cut-off: word confidence 0.25** (Whisper's own "no speech" estimate was 0.00 on every clip, so it can't be used).

### Not yet measured
- Real voices (Mac voices are cleaner): record clips in the app (Translation → Record test clips) and copy them here.
- Speed on the phone (the Mac's M2 Pro is several times faster).
