package com.jim.studentlens.translation

/** What to do with one piece of heard speech. */
sealed interface Decision {
    /** Show nothing (noise, Whisper guessing, its well-known made-up phrases). */
    data class Drop(val reason: String) : Decision
    /** The teacher's own speech (only translated if listeners want it). */
    data class Own(val text: String) : Decision
    /** Someone else, in another language: translate and show. */
    data class Foreign(val language: Language, val text: String) : Decision
}

/**
 * Turns what Whisper heard into a [Decision]. Two rules, both measured on the
 * test bench (whisper/bench/RESULTS.md) rather than guessed:
 *  - word confidence under [MIN_WORD_CONFIDENCE] is noise (noise clips: at most
 *    0.21; speech clips: 0.30 and up, but for one under loud chatter);
 *  - loops are cut ("You can't believe it." fifteen times, seen on the phone).
 * The language itself is chosen in the native engine (detector ranked among
 * the candidates), so there is no language threshold here – judging the raw
 * language score is what hid real Russian in the first version.
 */
object TranscriptFilter {

    const val MIN_WORD_CONFIDENCE = 0.25f

    /** Text Whisper is known to produce from silence or noise (learned from subtitled videos). */
    private val MADE_UP = listOf(
        "продолжение следует", "субтитры сделал", "субтитры создавал", "редактор субтитров", "спасибо за просмотр",
        "thank you for watching", "thanks for watching", "please subscribe",
        "字幕由", "请不吝点赞", "谢谢观看", "明镜与点点",
    )

    fun decide(language: Language?, text: String, wordConfidence: Float, mine: Language): Decision {
        if (language == null) return Decision.Drop("not one of the languages")
        val clean = collapseRepeats(text)
        val letters = clean.trim(' ', '.', '!', '?', '…', '。', '！', '？', ',', '，')
        if (letters.isEmpty() || letters.none { it.isLetterOrDigit() }) return Decision.Drop("no words")
        if (wordConfidence < MIN_WORD_CONFIDENCE) return Decision.Drop("noise (word confidence %.2f)".format(java.util.Locale.US, wordConfidence))
        val lower = clean.lowercase(java.util.Locale.ROOT)
        if (MADE_UP.any { it in lower }) return Decision.Drop("Whisper's made-up phrase")
        return if (language == mine) Decision.Own(clean) else Decision.Foreign(language, clean)
    }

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
}
