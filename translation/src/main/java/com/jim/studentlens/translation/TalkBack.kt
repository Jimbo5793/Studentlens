package com.jim.studentlens.translation

/** Which language the teacher's answers are spoken back in. */
sealed interface TalkBackTarget {
    data object Off : TalkBackTarget
    data class To(val language: Language) : TalkBackTarget
    /** The language of whoever last spoke to the teacher. */
    data object LastSpeaker : TalkBackTarget
}

/**
 * Talk-back mode: collects the teacher's whole answer, sentence by sentence,
 * and says when it is complete – so it is translated and spoken in one go
 * instead of interrupting the teacher after every sentence.
 *
 * The answer is complete when the teacher has said nothing for [pauseMs] after
 * their last sentence ended and nothing is still being heard or recognised.
 * When the other person speaks, what the teacher said before is dropped
 * ([clear]): an answer is what comes after the question.
 *
 * Not thread-safe: use from one thread (the main thread).
 */
class TalkBack(private val pauseMs: Long = DEFAULT_PAUSE_MS) {

    private val parts = mutableListOf<String>()
    private var lastEndMs = 0L

    val isCollecting: Boolean get() = parts.isNotEmpty()

    /** A sentence of the teacher's that ended (was spoken) at [endedAtMs]. */
    fun addOwn(text: String, endedAtMs: Long) {
        parts += text.trim()
        lastEndMs = maxOf(lastEndMs, endedAtMs)
    }

    /**
     * The whole answer if it is complete, else null. [busy]: speech is being heard
     * or is waiting to be recognised right now (the teacher may still be talking).
     */
    fun takeIfDone(nowMs: Long, busy: Boolean): String? {
        if (parts.isEmpty() || busy || nowMs - lastEndMs < pauseMs) return null
        return take()
    }

    /** The teacher asked for it ("Speak my answer now"): the answer so far, now. */
    fun takeNow(): String? = if (parts.isEmpty()) null else take()

    /** The other person spoke: what the teacher said before was not an answer to it. */
    fun clear() = parts.clear()

    private fun take(): String {
        val answer = parts.joinToString(" ")
        parts.clear()
        return answer
    }

    companion object {
        /** On top of the ~0.7 s pause that ends a sentence: about 2 s of silence in all. */
        const val DEFAULT_PAUSE_MS = 1500L
    }
}
