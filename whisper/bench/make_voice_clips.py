#!/usr/bin/env python3
"""
Starter clips for the bench, made with the Mac's own voices (say), so there is
something to measure before real recordings exist. Mac voices are cleaner than
real people, so these are the easy case: real clips (recorded in the app) matter more.

For every sentence: the clean clip, one with room noise, one with background
chatter in another language, and a quiet one. Plus noise-only clips.
All written to clips/ as 16 kHz mono 16-bit WAV, named <language>_<voice>_<n>[_variant].wav.
"""
import os
import random
import struct
import subprocess
import tempfile
import wave

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, "clips")
RATE = 16000

VOICES = {
    "en": ["Samantha", "Daniel", "Karen", "Rishi"],
    "ru": ["Milena"],
    "zh": ["Tingting", "Meijia"],
}

SENTENCES = {
    "en": [
        "Good morning everyone, please sit down.",
        "Open your laptops and log in to the course page.",
        "Oh no.",
        "Okay.",
        "Yes, exactly.",
        "Can you hear me at the back?",
        "The deadline for the project is next Friday.",
        "Who wants to answer the first question?",
        "Thank you.",
        "Let's take a short break.",
    ],
    "ru": [
        "Здравствуйте, меня зовут Анна.",
        "Я студентка второго курса.",
        "Да.",
        "Спасибо.",
        "Скажите, пожалуйста, где находится библиотека?",
        "Можно задать вопрос?",
        "Я не понимаю это задание.",
        "Когда будет экзамен?",
        "Девушка, вы хотите картошку?",
        "Извините, я опоздал.",
    ],
    "zh": [
        "大家好，今天我们学习计算机网络。",
        "老师，我有一个问题。",
        "谢谢。",
        "是的。",
        "请问图书馆在哪里？",
        "我不明白这个作业。",
        "考试是什么时候？",
        "对不起，我迟到了。",
        "可以再说一遍吗？",
        "我叫李明，是二年级的学生。",
    ],
}


def say(voice, text, path):
    subprocess.run(["say", "-v", voice, "-o", path, "--data-format=LEI16@16000", text], check=True)


def read(path):
    with wave.open(path) as w:
        assert w.getframerate() == RATE and w.getnchannels() == 1 and w.getsampwidth() == 2, path
        data = w.readframes(w.getnframes())
    return list(struct.unpack("<%dh" % (len(data) // 2), data))


def write(path, samples):
    clipped = [max(-32768, min(32767, int(s))) for s in samples]
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(struct.pack("<%dh" % len(clipped), *clipped))


def rms(samples):
    return (sum(s * s for s in samples) / max(1, len(samples))) ** 0.5


def pad(samples, seconds=0.3):
    silence = [0] * int(RATE * seconds)
    return silence + samples + silence


def room_noise(n, level, rng):
    # Brownish noise: a fan / air conditioning hum
    out, v = [], 0.0
    for _ in range(n):
        v = 0.98 * v + rng.gauss(0, 1)
        out.append(v)
    scale = level / max(1e-9, rms(out))
    return [x * scale for x in out]


def mix(speech, background, snr_db):
    bg = (background * (len(speech) // max(1, len(background)) + 1))[: len(speech)]
    scale = rms(speech) / max(1e-9, rms(bg)) / (10 ** (snr_db / 20))
    return [s + b * scale for s, b in zip(speech, bg)]


def main():
    os.makedirs(OUT, exist_ok=True)
    rng = random.Random(7)
    made = {}
    with tempfile.TemporaryDirectory() as tmp:
        for lang, voices in VOICES.items():
            for v, voice in enumerate(voices):
                for i, sentence in enumerate(SENTENCES[lang]):
                    # Spread sentences over the voices so each language has ~10-20 clips
                    if len(voices) > 1 and i % len(voices) != v and lang != "en":
                        continue
                    if lang == "en" and i % 2 != v % 2:
                        continue
                    raw = os.path.join(tmp, "raw.wav")
                    say(voice, sentence, raw)
                    s = pad(read(raw))
                    made.setdefault(lang, []).append(s)
                    base = f"{lang}_{voice.lower()}_{i:02d}"
                    write(os.path.join(OUT, base + ".wav"), s)
                    write(os.path.join(OUT, base + "_noise.wav"), mix(s, room_noise(len(s), 1000, rng), snr_db=10))
                    write(os.path.join(OUT, base + "_quiet.wav"), [x * 0.15 for x in s])
        # Chatter: speech over a quieter other-language voice
        for lang, clips in made.items():
            others = [c for l, cs in made.items() if l != lang for c in cs]
            for k, s in enumerate(clips[:6]):
                write(os.path.join(OUT, f"{lang}_chatter_{k:02d}.wav"), mix(s, rng.choice(others), snr_db=12))
        for k in range(4):
            write(os.path.join(OUT, f"noise_room_{k}.wav"), room_noise(RATE * 3, 300 + 400 * k, rng))
    print(f"{len(os.listdir(OUT))} clips in {OUT}")


if __name__ == "__main__":
    main()
