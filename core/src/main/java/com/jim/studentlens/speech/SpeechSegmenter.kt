package com.jim.studentlens.speech

import kotlin.math.max
import kotlin.math.sqrt

/** Tunable numbers for [SpeechSegmenter]. 16 kHz mono audio, as Whisper expects. */
data class SegmenterConfig(
    val sampleRate: Int = 16_000,
    /** Loudness is measured in blocks of this length. */
    val blockMs: Int = 30,
    /** Speech = this many times louder than the background noise... */
    val speechFactor: Float = 3f,
    /**
     * ...and at least this loud (RMS of 16-bit samples), so a silent room isn't "speech".
     * Measured on the phone: quiet room 25–60, speech from about a metre 400–2000.
     */
    val minSpeechLevel: Float = 150f,
    /**
     * How fast the background-noise estimate follows a louder room (per 30 ms block):
     * slowly (about 6 s), so the soft parts of speech between words are not taken
     * for noise. It follows a quieter room at once.
     */
    val noiseRise: Float = 0.005f,
    /** Speech starts after this many loud blocks in a row (a cough or a click is shorter). */
    val startBlocks: Int = 3,
    /** A sentence ends after this much quiet... */
    val endSilenceMs: Int = 700,
    /** ...or when it gets this long (subtitles must not lag far behind). */
    val maxSegmentMs: Int = 8_000,
    /** Shorter pieces are dropped (Whisper invents words for tiny snippets). */
    val minSegmentMs: Int = 500,
    /** Audio kept from just before speech started, so the first syllable isn't cut. */
    val preRollMs: Int = 300,
)

/**
 * Cuts a continuous microphone stream into pieces of speech ("sentences") for
 * Whisper, which transcribes whole pieces rather than a live stream.
 *
 * Simple and predictable, no model: the loudness of each 30 ms block is
 * compared with a slowly adapting background-noise level. Speech starts after
 * a few loud blocks in a row and ends after a pause; very long speech is cut
 * so subtitles keep up.
 *
 * Not thread-safe: feed it from the recording thread.
 */
class SpeechSegmenter(private val config: SegmenterConfig = SegmenterConfig()) {

    private val blockSize = config.sampleRate * config.blockMs / 1000
    private val pending = ShortArray(blockSize)
    private var pendingCount = 0

    private var noise = config.minSpeechLevel / config.speechFactor
    private var loudRun = 0
    private var quietMs = 0
    private var inSpeech = false
    private val preRoll = ArrayDeque<ShortArray>()
    private val segment = ArrayList<ShortArray>()

    /** Background noise level right now (for the settings screen / debugging). */
    val noiseLevel: Float get() = noise

    /** Loudest 30 ms block since the last [takePeak] call (for diagnostics). */
    private var peak = 0f

    /** Returns the loudest level since the last call and starts over. */
    fun takePeak(): Float = peak.also { peak = 0f }

    /** The level a block must reach right now to count as speech. */
    val speechThreshold: Float get() = max(noise * config.speechFactor, config.minSpeechLevel)

    /** Feeds [count] samples; returns the finished pieces of speech (as floats -1..1), usually none. */
    fun feed(samples: ShortArray, count: Int = samples.size): List<FloatArray> {
        val done = mutableListOf<FloatArray>()
        var i = 0
        while (i < count) {
            val n = minOf(blockSize - pendingCount, count - i)
            System.arraycopy(samples, i, pending, pendingCount, n)
            pendingCount += n
            i += n
            if (pendingCount == blockSize) {
                block(pending.copyOf())?.let { done += it }
                pendingCount = 0
            }
        }
        return done
    }

    /** Ends any speech in progress (e.g. listening stopped) and returns it if long enough. */
    fun flush(): FloatArray? {
        val out = if (inSpeech) finish() else null
        reset()
        return out
    }

    private fun block(b: ShortArray): FloatArray? {
        val level = rms(b)
        if (level > peak) peak = level
        val loud = level >= max(noise * config.speechFactor, config.minSpeechLevel)

        if (!inSpeech) {
            // Learn the background only from quiet blocks: down at once, up slowly
            if (!loud) noise = if (level < noise) level else noise + (level - noise) * config.noiseRise
            preRoll.addLast(b)
            while (preRoll.size * config.blockMs > config.preRollMs + config.blockMs * config.startBlocks) preRoll.removeFirst()
            loudRun = if (loud) loudRun + 1 else 0
            if (loudRun >= config.startBlocks) {
                inSpeech = true
                quietMs = 0
                segment.clear()
                segment.addAll(preRoll)
                preRoll.clear()
            }
            return null
        }

        segment += b
        quietMs = if (loud) 0 else quietMs + config.blockMs
        val lengthMs = segment.size * config.blockMs
        return if (quietMs >= config.endSilenceMs || lengthMs >= config.maxSegmentMs) {
            val out = finish()
            reset()
            out
        } else null
    }

    private fun finish(): FloatArray? {
        // Leave out the trailing silence, but keep a little of it
        val keepBlocks = segment.size - maxOf(0, quietMs / config.blockMs - 3)
        val speechMs = keepBlocks * config.blockMs
        if (speechMs < config.minSegmentMs) return null
        val out = FloatArray(keepBlocks * blockSize)
        for (k in 0 until keepBlocks) {
            val b = segment[k]
            for (j in b.indices) out[k * blockSize + j] = b[j] / 32768f
        }
        return out
    }

    private fun reset() {
        inSpeech = false
        loudRun = 0
        quietMs = 0
        segment.clear()
        preRoll.clear()
        pendingCount = 0
    }

    private fun rms(b: ShortArray): Float {
        var sum = 0.0
        for (s in b) sum += s.toDouble() * s
        return sqrt(sum / b.size).toFloat()
    }
}
