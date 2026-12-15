package com.jim.studentlens.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SpeechSegmenterTest {

    private val rate = 16_000

    private fun quiet(ms: Int) = ShortArray(rate * ms / 1000) { ((it * 7919) % 41 - 20).toShort() } // faint noise
    private fun tone(ms: Int, amplitude: Int = 4000) =
        ShortArray(rate * ms / 1000) { (amplitude * sin(2 * PI * 220 * it / rate)).toInt().toShort() }

    /** Feeds in 20 ms chunks, like a microphone. */
    private fun SpeechSegmenter.play(vararg parts: ShortArray): List<FloatArray> {
        val all = parts.reduce { a, b -> a + b }
        val out = mutableListOf<FloatArray>()
        var i = 0
        while (i < all.size) {
            val n = minOf(320, all.size - i)
            out += feed(all.copyOfRange(i, i + n))
            i += n
        }
        return out
    }

    @Test
    fun aSentenceBetweenPausesIsOnePiece() {
        val pieces = SpeechSegmenter().play(quiet(1000), tone(1500), quiet(1000))
        assertEquals(1, pieces.size)
        val seconds = pieces[0].size / rate.toFloat()
        assertTrue("about 1.5 s plus a little before and after, was $seconds", seconds in 1.5f..2.2f)
    }

    @Test
    fun twoSentencesAreTwoPieces() {
        assertEquals(2, SpeechSegmenter().play(quiet(500), tone(1000), quiet(1000), tone(1000), quiet(1000)).size)
    }

    @Test
    fun aClickIsIgnored() {
        assertTrue(SpeechSegmenter().play(quiet(500), tone(60), quiet(1500)).isEmpty())
    }

    @Test
    fun silenceIsNothing() {
        val s = SpeechSegmenter()
        assertTrue(s.play(quiet(5000)).isEmpty())
        assertNull(s.flush())
    }

    @Test
    fun longSpeechIsCutSoSubtitlesKeepUp() {
        val pieces = SpeechSegmenter().play(quiet(500), tone(20_000), quiet(1000))
        assertTrue(pieces.size >= 3)
        assertTrue(pieces.all { it.size <= rate * 8.4 })
    }

    @Test
    fun flushReturnsSpeechInProgress() {
        val s = SpeechSegmenter()
        s.play(quiet(500), tone(1200))
        val piece = s.flush()
        assertTrue(piece != null && piece.size >= rate)
    }

    @Test
    fun softSpeechAfterAPauseIsStillSpeech() {
        // Found on the phone: a quiet speaker (peaks ~1000) with soft syllables between
        // sentences. The soft parts must not raise the noise level so far that the
        // next sentence no longer counts as speech.
        val s = SpeechSegmenter()
        val pieces = s.play(quiet(1000), tone(1500, 1000), tone(800, 250), tone(1500, 1000), quiet(1500))
        assertTrue("both sentences heard, got ${pieces.size}", pieces.isNotEmpty())
        val seconds = pieces.sumOf { it.size } / rate.toFloat()
        assertTrue("most of the 3.8 s kept, was $seconds", seconds >= 3.0f)
    }

    @Test
    fun aQuietSpeakerIsHeard() {
        assertEquals(1, SpeechSegmenter().play(quiet(1000), tone(1500, 600), quiet(1000)).size)
    }
}
