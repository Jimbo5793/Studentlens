package com.jim.studentlens.translation

import org.junit.Assert.assertEquals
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
    fun foreignSpeechIsTranslatedOwnSpeechIsNot() {
        val ru = TranscriptFilter.decide(Language.RUSSIAN, "Меня зовут Джеймс", 0.95f, mine = Language.ENGLISH)
        assertEquals(Decision.Foreign(Language.RUSSIAN, "Меня зовут Джеймс"), ru)
        val en = TranscriptFilter.decide(Language.ENGLISH, "It's broken again.", 0.77f, mine = Language.ENGLISH)
        assertEquals(Decision.Own("It's broken again."), en)
    }

    @Test
    fun realRussianWithALowLanguageScoreIsNoLongerHidden() {
        // Seen on the phone: word confidence 0.95, language score 0.19 -> hidden by the first version
        assertTrue(TranscriptFilter.decide(Language.RUSSIAN, "Меня зовут Джеймс", 0.95f, Language.ENGLISH) is Decision.Foreign)
    }

    @Test
    fun noiseAndEmptyTextAreDropped() {
        // Bench: noise clips reach at most 0.21
        assertTrue(TranscriptFilter.decide(Language.ENGLISH, "you", 0.21f, Language.ENGLISH) is Decision.Drop)
        assertTrue(TranscriptFilter.decide(Language.RUSSIAN, " ... ", 0.9f, Language.ENGLISH) is Decision.Drop)
        assertTrue(TranscriptFilter.decide(null, "hola", 0.9f, Language.ENGLISH) is Decision.Drop)
        assertTrue(TranscriptFilter.decide(Language.RUSSIAN, "Продолжение следует...", 0.9f, Language.ENGLISH) is Decision.Drop)
    }

    @Test
    fun loopsAreCutBeforeShowing() {
        val d = TranscriptFilter.decide(Language.RUSSIAN, "Да, да, да, да, да, понятно.", 0.8f, Language.ENGLISH)
        assertEquals(Decision.Foreign(Language.RUSSIAN, "Да, понятно."), d)
    }
}
