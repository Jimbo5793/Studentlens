package com.jim.studentlens.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptFilterTest {

    @Test
    fun loopsSeenOnThePhoneAreCutToOneCopy() {
        assertEquals("You can't believe it",
            TranscriptFilter.collapseRepeats("You can't believe it. ".repeat(15) + "You"))
        assertEquals("Офига, афига",
            TranscriptFilter.collapseRepeats("Офига, " + "афига, ".repeat(13) + "афига"))
        assertEquals("of officers, officer, what the fuck?",
            TranscriptFilter.collapseRepeats("of officers, officer, officer, officer, officer, officer, officer, what the fuck?"))
    }

    @Test
    fun chineseLoopsToo() {
        assertEquals("谢谢", TranscriptFilter.collapseRepeats("谢谢谢谢谢谢谢谢"))
    }

    @Test
    fun normalSentencesAreLeftAlone() {
        val s = listOf(
            "Здравствуйте, меня зовут Анна, я студентка второго курса.",
            "Today we will talk about computer networks.",
            "大家好，今天我们学习计算机网络。",
            "No, no, I said that.", // a word twice is speech, not a loop
        )
        s.forEach { assertEquals(it, TranscriptFilter.collapseRepeats(it)) }
    }

    @Test
    fun foreignTextNeedsWhisperToBeSure() {
        // English speaker taken for Russian: language score 0.18
        assertFalse(TranscriptFilter.isTrustedForeign("ru", "en", languageProbability = 0.18f, confidence = 0.7f))
        // Low word confidence
        assertFalse(TranscriptFilter.isTrustedForeign("ru", "en", languageProbability = -1f, confidence = 0.3f))
        // Clear Russian
        assertTrue(TranscriptFilter.isTrustedForeign("ru", "en", languageProbability = -1f, confidence = 0.8f))
        assertTrue(TranscriptFilter.isTrustedForeign("zh", "en", languageProbability = 0.9f, confidence = 0.8f))
        // The teacher's own language is never "foreign"
        assertFalse(TranscriptFilter.isTrustedForeign("en", "en", languageProbability = -1f, confidence = 0.99f))
    }
}
