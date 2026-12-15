package com.jim.studentlens.whisper

import java.io.Closeable
import java.io.File

/**
 * OpenAI's Whisper speech recognition, offline on the phone through whisper.cpp,
 * with an existing multilingual model (see [WhisperModel]) – nothing is trained.
 *
 * [hear] runs src/main/cpp/speech_engine.cpp, the same code the test bench
 * (whisper/bench) measures on the Mac: Whisper's language detector ranks only
 * the candidate languages, then the speech is transcribed in the winner.
 *
 * Not thread-safe: use one instance from one thread.
 */
class WhisperEngine private constructor(private var handle: Long, private val threads: Int) : Closeable {

    /** What was heard in one piece of speech. */
    data class Heard(
        /** Whisper code of the chosen language, e.g. "ru". */
        val language: String,
        val text: String,
        /** Average probability of the words (0..1): low = noise or guessing. */
        val wordConfidence: Float,
        /** Detector score per candidate language, summing to 1. */
        val detector: Map<String, Float>,
        val ms: Int,
        val detectorMs: Int,
    )

    /**
     * [languages]: candidate Whisper codes, the teacher's own first. [prefer]: a language
     * kept unless the detector is clearly sure (>= 0.8) of another – e.g. that of the
     * sentence this piece continues. Null on failure.
     */
    fun hear(audio: FloatArray, languages: List<String>, prefer: String? = null): Heard? {
        check(handle != 0L) { "closed" }
        val r = nativeHear(handle, audio, languages.toTypedArray(), prefer, threads) ?: return null
        if (r[0].isEmpty()) return null // nothing was transcribed
        val detector = r[4].split(',').filter { '=' in it }.associate { it.substringBefore('=') to (it.substringAfter('=').toFloatOrNull() ?: 0f) }
        return Heard(r[0], r[1].trim(), r[2].toFloatOrNull() ?: 0f, detector, r[5].toIntOrNull() ?: 0, r[6].toIntOrNull() ?: 0)
    }

    override fun close() {
        if (handle != 0L) nativeFree(handle)
        handle = 0
    }

    companion object {
        init {
            System.loadLibrary("whisper_jni")
        }

        /** The detector's window: 512 = 10 s, the most accurate on the bench (whisper/bench/RESULTS.md). */
        const val DETECTOR_WINDOW = 512

        /** Loads a ggml model file (a second or two). Null if it can't be loaded. */
        fun load(model: File, threads: Int): WhisperEngine? =
            nativeInit(model.absolutePath, DETECTOR_WINDOW, threads).takeIf { it != 0L }?.let { WhisperEngine(it, threads) }

        @JvmStatic private external fun nativeInit(modelPath: String, detectAudioCtx: Int, threads: Int): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeHear(handle: Long, audio: FloatArray, languages: Array<String>, prefer: String?, threads: Int): Array<String>?
    }
}
