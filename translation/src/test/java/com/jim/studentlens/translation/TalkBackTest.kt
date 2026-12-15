package com.jim.studentlens.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkBackTest {

    @Test
    fun theWholeAnswerComesOutOnceTheTeacherIsDone() {
        val t = TalkBack(pauseMs = 1500)
        t.addOwn("The library is on the second floor.", endedAtMs = 1000)
        t.addOwn("It closes at six.", endedAtMs = 3000)
        assertNull(t.takeIfDone(nowMs = 4000, busy = false)) // only 1 s after the last sentence
        assertEquals("The library is on the second floor. It closes at six.", t.takeIfDone(nowMs = 4600, busy = false))
        assertFalse(t.isCollecting)
        assertNull(t.takeIfDone(nowMs = 9000, busy = false)) // said once only
    }

    @Test
    fun notWhileSpeechIsStillBeingHeardOrRecognised() {
        val t = TalkBack(pauseMs = 1500)
        t.addOwn("First part.", endedAtMs = 1000)
        assertNull(t.takeIfDone(nowMs = 5000, busy = true))
        assertEquals("First part.", t.takeIfDone(nowMs = 5000, busy = false))
    }

    @Test
    fun aSentenceRecognisedLateStillCountsFromWhenItWasSpoken() {
        val t = TalkBack(pauseMs = 1500)
        t.addOwn("One.", endedAtMs = 1000)
        t.addOwn("Two.", endedAtMs = 2000) // recognised later than "now" below would suggest
        assertNull(t.takeIfDone(nowMs = 3000, busy = false))
        assertEquals("One. Two.", t.takeIfDone(nowMs = 3500, busy = false))
    }

    @Test
    fun takeNowGivesWhatThereIs() {
        val t = TalkBack()
        assertNull(t.takeNow())
        t.addOwn("Yes.", endedAtMs = 0)
        assertTrue(t.isCollecting)
        assertEquals("Yes.", t.takeNow())
    }
}
