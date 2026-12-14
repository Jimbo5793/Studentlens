package com.jim.studentlens.recognition

import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.students.Student

/**
 * Decides, frame by frame, whether a name may be shown. The rule is "never
 * show a best guess": a student is shown only when ALL of these hold:
 *  1. best score >= matchThreshold                (similar enough)
 *  2. best - second best >= minMargin             (clearly better than anyone else)
 *  3. the same student passed 1 and 2 in the last requiredConsecutiveFrames
 *     frames in a row                             (not a one-frame fluke)
 * Any frame that fails – or where no matching was attempted – resets the count.
 *
 * Once confirmed, NameTracker keeps the name on the face while it stays in view.
 *
 * With only one student enrolled, the "second best" is taken as 0.
 * Keeps state between frames, so use one instance per camera stream.
 */
class IdentityDecider(private val config: RecognitionConfig) {

    data class Decision(
        /** The student to show, or null to show nothing. */
        val student: Student?,
        val best: Candidate?,
        val secondBestScore: Float?,
        val margin: Float?,
        /** Short explanation for the debug overlay and the log. */
        val status: String,
        /** The second-best student, if any (e.g. who a face was confused with). */
        val runnerUp: Candidate? = null,
    )

    private var streakStudentId: String? = null
    private var streak = 0

    /** No matching happened this frame (no face, face turned away, ...). */
    fun noAttempt(reason: String): Decision {
        reset()
        return Decision(null, null, null, null, reason)
    }

    fun decide(candidates: List<Candidate>): Decision {
        val best = candidates.firstOrNull() ?: return noAttempt("no students enrolled")
        val runnerUp = candidates.getOrNull(1)
        val second = runnerUp?.score
        val margin = best.score - (second ?: 0f)

        val failure = when {
            best.score < config.matchThreshold -> "below threshold"
            margin < config.minMargin -> "margin too small"
            else -> null
        }
        if (failure != null) {
            reset()
            return Decision(null, best, second, margin, failure, runnerUp)
        }

        if (best.student.id == streakStudentId) {
            streak++
        } else {
            streakStudentId = best.student.id
            streak = 1
        }

        val needed = config.requiredConsecutiveFrames
        return if (streak >= needed) {
            Decision(best.student, best, second, margin, "showing", runnerUp)
        } else {
            Decision(null, best, second, margin, "agreeing $streak/$needed", runnerUp)
        }
    }

    private fun reset() {
        streakStudentId = null
        streak = 0
    }
}
