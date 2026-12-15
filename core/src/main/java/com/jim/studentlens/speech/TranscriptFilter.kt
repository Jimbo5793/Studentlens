package com.jim.studentlens.speech

/**
 * Cleans up what Whisper heard before it is translated and shown.
 *
 * Found on the phone with the fast (base) model:
 *  - It loops: "You can't believe it. You can't believe it. ..." fifteen times.
 *    A phrase repeated [MIN_REPEATS] or more times in a row is kept once.
 *  - It takes the teacher's own speech for another language ("Офига, афига"
 *    from English) – always with a low language score (0.18–0.24) or low word
 *    confidence. Foreign text is only shown when Whisper was reasonably sure;
 *    otherwise it is most likely the teacher, whose speech isn't shown anyway.
 */
object TranscriptFilter {

    /** Average word (token) probability below which "foreign" text is not trusted. */
    const val MIN_FOREIGN_CONFIDENCE = 0.5f
    /** Language probability below which "foreign" text is not trusted (when Whisper had to be asked). */
    const val MIN_FOREIGN_LANGUAGE_PROBABILITY = 0.5f
    private const val MIN_REPEATS = 3

    // A phrase of 2+ characters followed by itself at least twice more, with spaces or punctuation between.
    // In Latin and Cyrillic text it must start at the start of a word ("фига, а" inside "Офига, афига" is no loop);
    // Chinese has no spaces, so there it may start anywhere.
    private val REPEAT = Regex("(?<![\\p{IsLatin}\\p{IsCyrillic}\\p{N}])(.{2,}?)(?:[\\s,.!?;:、，。！？]*\\1){${MIN_REPEATS - 1},}", RegexOption.IGNORE_CASE)

    /**
     * "a, a, a, b" -> "a, b"; text without loops comes back unchanged. A loop cut off
     * mid-phrase ("… believe it. You") loses the leftover start of the phrase too.
     */
    fun collapseRepeats(text: String): String {
        var out = text
        // A few rounds: collapsing a long phrase can expose another loop
        for (i in 0 until 3) {
            val m = REPEAT.find(out) ?: break
            val phrase = m.groupValues[1]
            var rest = out.substring(m.range.last + 1)
            val leftover = rest.trim(*SEPARATORS)
            if (leftover.isNotEmpty() && phrase.trim(*SEPARATORS).startsWith(leftover, ignoreCase = true)) rest = ""
            out = out.substring(0, m.range.first) + phrase + rest
        }
        return out.trim()
    }

    private val SEPARATORS = charArrayOf(' ', ',', '.', '!', '?', ';', ':', '、', '，', '。', '！', '？')

    /**
     * Whether text in [language] should be treated as foreign speech (translated
     * and shown) rather than the teacher's [mine]. [languageProbability] is -1
     * when Whisper didn't need to be asked.
     */
    fun isTrustedForeign(language: String, mine: String, languageProbability: Float, confidence: Float): Boolean {
        if (language == mine) return false
        if (confidence < MIN_FOREIGN_CONFIDENCE) return false
        if (languageProbability >= 0f && languageProbability < MIN_FOREIGN_LANGUAGE_PROBABILITY) return false
        return true
    }
}
