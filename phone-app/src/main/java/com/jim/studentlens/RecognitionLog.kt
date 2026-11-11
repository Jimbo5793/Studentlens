package com.jim.studentlens

import android.os.SystemClock
import com.jim.studentlens.display.DebugInfo
import com.jim.studentlens.display.Display
import com.jim.studentlens.recognition.FaceResult
import com.jim.studentlens.students.Student

/**
 * A "display" that writes recognition results to the diagnostics file, so a
 * test can be reviewed afterwards (Samsung's system log is overwritten within
 * minutes). Records every time the card appears or changes, plus a summary
 * every [SUMMARY_MS]: frames, speed, why names were or weren't shown, and the
 * best-matching student's scores – e.g. to see why one face is slow to appear.
 */
class RecognitionLog(private val diagnostics: Diagnostics) : Display {

    private var shownId: String? = null
    private var windowStartMs = SystemClock.elapsedRealtime()
    private var frames = 0
    private var totalMs = 0L
    private val statuses = mutableMapOf<String, Int>()
    /** Per best-matching name: count, sum and max of scores. */
    private val scores = mutableMapOf<String, FloatArray>()

    override fun showFaces(faces: List<FaceResult>, primary: FaceResult?, frameWidth: Int, frameHeight: Int) = Unit

    @Synchronized
    override fun showCard(student: Student?) {
        if (student?.id == shownId) return
        shownId = student?.id
        diagnostics.log(if (student != null) "CARD shown: ${student.details.name}" else "card hidden")
    }

    @Synchronized
    override fun showDebug(info: DebugInfo) {
        frames++
        totalMs += info.totalMs
        // "agreeing 3/5" -> "agreeing", "not frontal (turn 25°)" -> "not frontal"
        val status = info.status.substringBefore(" (").replace(Regex(" \\d+/\\d+$"), "")
        statuses[status] = (statuses[status] ?: 0) + 1
        val name = info.bestName
        val score = info.bestScore
        if (name != null && score != null) {
            val s = scores.getOrPut(name) { floatArrayOf(0f, 0f, 0f) }
            s[0] += 1f
            s[1] += score
            s[2] = maxOf(s[2], score)
        }

        val now = SystemClock.elapsedRealtime()
        if (now - windowStartMs < SUMMARY_MS) return
        val statusText = statuses.entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" }
        val scoreText = scores.entries.joinToString { (n, s) -> "%s avg %.2f max %.2f (%d)".format(n, s[1] / s[0], s[2], s[0].toInt()) }
        diagnostics.log("last ${(now - windowStartMs) / 1000}s: $frames frames, avg ${totalMs / frames} ms | $statusText | best: ${scoreText.ifEmpty { "-" }}")
        windowStartMs = now
        frames = 0
        totalMs = 0
        statuses.clear()
        scores.clear()
    }

    private companion object {
        const val SUMMARY_MS = 5000L
    }
}
