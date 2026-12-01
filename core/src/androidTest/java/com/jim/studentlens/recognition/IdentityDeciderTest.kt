package com.jim.studentlens.recognition

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.recognition.TestData.student
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IdentityDeciderTest {

    private val config = RecognitionConfig() // threshold 0.6, margin 0.1, 5 frames
    private val anna = student("anna")
    private val ben = student("ben")

    private fun ranked(annaScore: Float, benScore: Float) =
        listOf(Candidate(anna, annaScore), Candidate(ben, benScore)).sortedByDescending { it.score }

    @Test
    fun showsNameOnlyAfterFiveConfidentFramesInARow() {
        val decider = IdentityDecider(config)
        repeat(4) { i ->
            val d = decider.decide(ranked(0.8f, 0.5f))
            assertNull(d.student)
            assertEquals("agreeing ${i + 1}/5", d.status)
        }
        assertEquals(anna, decider.decide(ranked(0.8f, 0.5f)).student)
    }

    @Test
    fun belowThresholdIsNeverShown() {
        val decider = IdentityDecider(config)
        repeat(10) {
            val d = decider.decide(ranked(0.59f, 0.1f))
            assertNull(d.student)
            assertEquals("below threshold", d.status)
        }
    }

    @Test
    fun closeSecondBestBlocksTheName() {
        val decider = IdentityDecider(config)
        repeat(10) {
            val d = decider.decide(ranked(0.85f, 0.8f))
            assertNull(d.student)
            assertEquals("margin too small", d.status)
        }
    }

    @Test
    fun oneBadFrameRestartsTheCount() {
        val decider = IdentityDecider(config)
        repeat(4) { decider.decide(ranked(0.8f, 0.5f)) }
        decider.decide(ranked(0.5f, 0.4f)) // below threshold
        assertEquals("agreeing 1/5", decider.decide(ranked(0.8f, 0.5f)).status)
    }

    @Test
    fun noAttemptRestartsTheCount() {
        val decider = IdentityDecider(config)
        repeat(4) { decider.decide(ranked(0.8f, 0.5f)) }
        decider.noAttempt("switched face")
        assertNull(decider.decide(ranked(0.8f, 0.5f)).student)
    }

    @Test
    fun aDifferentWinnerRestartsTheCount() {
        val decider = IdentityDecider(config)
        repeat(4) { decider.decide(ranked(0.8f, 0.5f)) }
        assertEquals("agreeing 1/5", decider.decide(ranked(0.5f, 0.8f)).status)
    }

    @Test
    fun withOneStudentTheSecondBestCountsAsZero() {
        val decider = IdentityDecider(config)
        var d = decider.decide(listOf(Candidate(anna, 0.65f)))
        repeat(4) { d = decider.decide(listOf(Candidate(anna, 0.65f))) }
        assertEquals(anna, d.student)
        assertEquals(0.65f, d.margin!!, 1e-6f)
    }

    @Test
    fun noStudentsEnrolled() {
        assertEquals("no students enrolled", IdentityDecider(config).decide(emptyList()).status)
    }
}
