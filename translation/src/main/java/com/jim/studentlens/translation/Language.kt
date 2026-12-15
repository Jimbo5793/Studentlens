package com.jim.studentlens.translation

import java.util.Locale

/** The languages live translation works with: Whisper's code, ML Kit's code, a voice for reading aloud. */
enum class Language(val whisper: String, val mlKit: String, val locale: Locale, val label: String, val tag: String) {
    ENGLISH("en", "en", Locale.ENGLISH, "English", "EN"),
    RUSSIAN("ru", "ru", Locale.forLanguageTag("ru-RU"), "Русский", "RU"),
    CHINESE("zh", "zh", Locale.SIMPLIFIED_CHINESE, "中文", "ZH");

    companion object {
        fun ofWhisper(code: String) = entries.firstOrNull { it.whisper == code }
    }
}
