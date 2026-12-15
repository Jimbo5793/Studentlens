package com.jim.studentlens.whisper

import java.io.Closeable
import java.io.File

/**
 * OpenAI's Whisper speech recognition, running offline on the phone through
 * whisper.cpp. Uses an existing multilingual model (ggml format, see
 * [WhisperModel]) – nothing is trained.
 *
 * Not thread-safe: use one instance from one thread.
 */
class WhisperEngine private constructor(private var handle: Long) : Closeable {

    /** What was said in one piece of audio. */
    data class Transcript(
        /** ISO code of the spoken language, one of those allowed (e.g. "ru"). */
        val language: String,
        val text: String,
        /** Whisper's own estimate that there was no speech at all (0..1); high = probably made-up text. */
        val noSpeechProbability: Float,
        /** How sure Whisper is about the language (0..1), or -1 if it was clear without asking. */
        val languageProbability: Float,
        /** Average probability of the text's tokens (0..1): low when Whisper was guessing. */
        val confidence: Float,
    )

    /**
     * Transcribes [audio] (16 kHz mono, -1..1). The language is detected, but only
     * [allowedLanguages] (Whisper codes such as "en", "ru", "zh") are considered.
     * Null on failure.
     */
    fun transcribe(audio: FloatArray, allowedLanguages: List<String>, threads: Int = 4): Transcript? {
        check(handle != 0L) { "closed" }
        val r = nativeTranscribe(handle, audio, allowedLanguages.toTypedArray(), threads) ?: return null
        return Transcript(r[0], r[1].trim(), r[2].toFloatOrNull() ?: 0f, r[3].toFloatOrNull() ?: 0f, r[4].toFloatOrNull() ?: 0f)
    }

    override fun close() {
        if (handle != 0L) nativeFree(handle)
        handle = 0
    }

    companion object {
        init {
            System.loadLibrary("whisper_jni")
        }

        /** Loads a ggml model file (takes a second or two). Null if it can't be loaded. */
        fun load(model: File): WhisperEngine? = nativeInit(model.absolutePath).takeIf { it != 0L }?.let(::WhisperEngine)

        @JvmStatic private external fun nativeInit(modelPath: String): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeTranscribe(handle: Long, audio: FloatArray, allowedLanguages: Array<String>, threads: Int): Array<String>?
    }
}
