package com.jim.studentlens.recognition

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.recognition.TestData.face
import com.jim.studentlens.recognition.TestData.student
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NameTrackerTest {

    private val config = RecognitionConfig() // lostFaceGraceMs = 500
    private val anna = student("anna")
    private val ben = student("ben")

    private fun confirmed(s: com.jim.studentlens.students.Student) = IdentityDecider.Decision(s, null, null, null, "showing")
    private val notConfirmed = IdentityDecider.Decision(null, null, null, null, "below threshold")

    @Test
    fun nameStaysWhileTheSameFaceIsInView() {
        val tracker = NameTracker(config)
        val f = face(100, 100, 200, 200, trackingId = 1)
        assertEquals(anna, tracker.update(listOf(f), f, confirmed(anna), 0))
        // Head turned away: no confirmation, but the face is still tracked
        for (t in 100L..10_000L step 100) {
            assertEquals(anna, tracker.update(listOf(f), f, notConfirmed, t))
        }
    }

    @Test
    fun nameStaysThroughABriefLossThenGoes() {
        val tracker = NameTracker(config)
        val f = face(100, 100, 200, 200, trackingId = 1)
        tracker.update(listOf(f), f, confirmed(anna), 0)
        assertEquals(anna, tracker.update(emptyList(), null, notConfirmed, 400))
        assertNull(tracker.update(emptyList(), null, notConfirmed, 600))
    }

    @Test
    fun nameMovesToAReacquiredFaceInTheSamePlace() {
        val tracker = NameTracker(config)
        val first = face(100, 100, 200, 200, trackingId = 1)
        tracker.update(listOf(first), first, confirmed(anna), 0)
        tracker.update(emptyList(), null, notConfirmed, 100)
        val again = face(105, 102, 205, 202, trackingId = 7) // new id, same place
        assertEquals(anna, tracker.update(listOf(again), again, notConfirmed, 200))
        assertEquals(7, tracker.followedTrackingId)
    }

    @Test
    fun nameIsDroppedWhenAnotherFaceBecomesTheChosenOne() {
        val tracker = NameTracker(config)
        val a = face(100, 100, 200, 200, trackingId = 1)
        val b = face(400, 100, 500, 200, trackingId = 2)
        tracker.update(listOf(a, b), a, confirmed(anna), 0)
        assertNull(tracker.update(listOf(a, b), b, notConfirmed, 100))
    }

    @Test
    fun aConfidentNewConfirmationReplacesTheName() {
        val tracker = NameTracker(config)
        val f = face(100, 100, 200, 200, trackingId = 1)
        tracker.update(listOf(f), f, confirmed(anna), 0)
        assertEquals(ben, tracker.update(listOf(f), f, confirmed(ben), 100))
    }

    @Test
    fun clearRemovesTheName() {
        val tracker = NameTracker(config)
        val f = face(100, 100, 200, 200, trackingId = 1)
        tracker.update(listOf(f), f, confirmed(anna), 0)
        tracker.clear()
        assertNull(tracker.followedTrackingId)
        assertNull(tracker.update(listOf(f), f, notConfirmed, 100))
    }
}
