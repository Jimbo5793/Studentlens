package com.jim.studentlens.display

import android.view.View
import android.widget.TextView
import com.jim.studentlens.recognition.TrackedFace
import com.jim.studentlens.students.Student
import java.util.Locale

/**
 * Display for the phone: face boxes with names on the overlay view, a green
 * HUD-style info card, and an optional debug panel in the top-left corner.
 */
class PhoneScreen(
    private val overlay: FaceOverlayView,
    private val card: TextView,
    private val debugText: TextView,
) : Display {

    @Volatile
    var debugEnabled = false
        private set

    override fun showFaces(faces: List<TrackedFace>, primary: TrackedFace?, frameWidth: Int, frameHeight: Int) {
        // Views may only be touched on the main (UI) thread
        overlay.post { overlay.setFaces(faces, primary, frameWidth, frameHeight) }
    }

    override fun showCard(student: Student?) {
        val text = student?.let {
            "${it.details.name.uppercase()}\n${it.details.groupAndRole}"
        }
        card.post {
            if (text == null) {
                card.visibility = View.GONE
            } else {
                card.text = text
                card.visibility = View.VISIBLE
            }
        }
    }

    override fun showDebug(info: DebugInfo) {
        if (!debugEnabled) return
        val text = format(info)
        debugText.post { debugText.text = text }
    }

    /** Call on the UI thread. */
    fun setDebugEnabled(enabled: Boolean) {
        debugEnabled = enabled
        debugText.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    /** The glasses camera's preview shows the whole image (fitted), so the boxes must be mapped the same way. Call on the UI thread. */
    fun setFit(fit: Boolean) {
        overlay.fit = fit
        overlay.invalidate()
    }

    /** The front-camera preview is mirrored, so the boxes must be mirrored too. Call on the UI thread. */
    fun setMirrored(mirrored: Boolean) {
        overlay.mirrored = mirrored
        overlay.invalidate()
    }

    private fun format(i: DebugInfo): String = buildString {
        appendLine("faces ${i.faceCount}  named ${i.namedFaces}  checked ${i.checkedFaces}")
        appendLine("turn ${i.yawDegrees.fmt("%+.0f°")}  tilt ${i.pitchDegrees.fmt("%+.0f°")}  sharp ${i.sharpness.fmt("%.0f")}")
        appendLine("status  ${i.status}")
        appendLine("best    ${i.bestScore.fmt("%.3f")}  ${i.bestName ?: ""}")
        appendLine("2nd     ${i.secondBestScore.fmt("%.3f")}")
        appendLine("margin  ${i.margin.fmt("%.3f")}")
        append("detect ${i.detectionMs} · embed ${i.embeddingMs.fmt("%d")} · match ${i.matchingMs.fmt("%d")} · total ${i.totalMs} ms")
    }

    private fun Any?.fmt(pattern: String): String = this?.let { pattern.format(Locale.US, it) } ?: "–"
}
