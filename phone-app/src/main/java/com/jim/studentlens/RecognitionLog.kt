package com.jim.studentlens

import android.os.SystemClock
import com.jim.studentlens.display.DebugInfo
import com.jim.studentlens.display.Display
import com.jim.studentlens.recognition.TrackedFace
import com.jim.studentlens.students.Student
import java.util.Locale

/**
 * A "display" that writes recognition results to the diagnostics file, so a
 * test can be reviewed afterwards (Samsung's system log is overwritten within
 * minutes). Records every time a name appears on or leaves a face, plus a summary
 * every [SUMMARY_MS]: frames, speed, why names were or weren't shown, and the
 * best-matching student's scores – e.g. to see why one face is slow to appear.
 *
 * Summaries in which no face was seen at all are not written; the next
 * summary says how long nobody was in view instead. That keeps the log small
 * while the app sits idle, without losing anything from the interesting parts.
 *
 * [log] writes one line (Diagnostics.log); [now] is in milliseconds.
 */
class RecognitionLog(
    private val log: (String) -> Unit,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) : Display {

    /** Names currently on a face, by student id. */
    private var named: Map<String, String> = emptyMap()
    private var windowStartMs = now()
    private var frames = 0
    private var totalMs = 0L
    private val statuses = mutableMapOf<String, Int>()
    /** Per best-matching name: count, sum and max of scores. */
    private val scores = mutableMapOf<String, FloatArray>()
    /** Time covered by skipped summaries with no face in view. */
    private var idleMs = 0L

    @Synchronized
    override fun showFaces(faces: List<TrackedFace>, primary: TrackedFace?, frameWidth: Int, frameHeight: Int) {
        val now = faces.mapNotNull { it.student }.associate { it.id to it.details.name }
        if (now.keys == named.keys) return
        val added = now.filterKeys { it !in named }.values.sorted()
        val gone = named.filterKeys { it !in now }.values.sorted()
        if (added.isNotEmpty()) log("NAMED: ${added.joinToString()}")
        if (gone.isNotEmpty()) log("name gone: ${gone.joinToString()}")
        named = now
    }

    override fun showCard(student: Student?) = Unit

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

        val now = now()
        val windowMs = now - windowStartMs
        if (windowMs < SUMMARY_MS) return

        if (statuses.keys == setOf(NO_FACE)) {
            idleMs += windowMs
        } else {
            val idleText = if (idleMs > 0) "after ${formatDuration(idleMs)} with no faces | " else ""
            val statusText = statuses.entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" }
            val scoreText = scores.entries.joinToString { (n, s) -> "%s avg %.2f max %.2f (%d)".format(Locale.US, n, s[1] / s[0], s[2], s[0].toInt()) }
            log("${idleText}last ${windowMs / 1000}s: $frames frames, avg ${totalMs / frames} ms | $statusText | best: ${scoreText.ifEmpty { "-" }}")
            idleMs = 0
        }
        windowStartMs = now
        frames = 0
        totalMs = 0
        statuses.clear()
        scores.clear()
    }

    private fun formatDuration(ms: Long): String {
        val s = ms / 1000
        return if (s >= 60) "${s / 60}m ${s % 60}s" else "${s}s"
    }

    private companion object {
        const val SUMMARY_MS = 5000L
        /** RecognitionPipeline's status when no face is in view. */
        const val NO_FACE = "no face"
    }
}
