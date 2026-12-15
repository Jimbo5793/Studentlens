package com.jim.studentlens.features

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import com.jim.studentlens.Diagnostics
import com.jim.studentlens.ModeAndAttendance
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.camera.PhoneCamera
import com.jim.studentlens.display.GlassesHud
import com.jim.studentlens.gestures.Gesture
import com.jim.studentlens.recognition.RecognitionPipeline
import com.jim.studentlens.snapshot.FaceIssue
import com.jim.studentlens.students.Student
import kotlin.concurrent.thread
import kotlin.math.hypot

/**
 * Ring focus: the teacher makes a ring with thumb and index finger around a
 * student (an "OK" sign held still) and the app focuses on whoever is inside it.
 *
 *  1. Show their card: for a few seconds the face nearest the ring's centre is
 *     the selected face instead of the one at the crosshair – checked first,
 *     boxed, its card shown.
 *  2. Look closer: if nobody in the ring is recognised within [LIVE_MS] (usually
 *     too far away for the live picture), a full-resolution photo is taken and
 *     only the area around the ring is searched and recognised.
 *  3. Mark present: with attendance running, a recognised student is marked
 *     present ("Focus" in the CSV); if not sure, they go on the review list.
 *
 * The glasses camera sits a few centimetres from the eye, so what the camera
 * sees inside the ring is slightly offset from what the teacher sees; taking
 * the face nearest the ring's centre (within about two ring sizes) absorbs that.
 */
class FocusFeature(
    private val activity: ComponentActivity,
    private val pipeline: RecognitionPipeline,
    private val camera: PhoneCamera,
    private val hud: GlassesHud,
    private val attendance: ModeAndAttendance,
    private val diagnostics: Diagnostics,
    private val onChanged: () -> Unit,
) : Feature {

    override val key = "focus"
    override val title = "Ring focus"
    override val description = "make a ring with thumb and index finger around a student to focus on them"

    override var isOn = false
        private set
    override val wantsGestures: Boolean get() = isOn

    private val main = Handler(Looper.getMainLooper())
    /** Incremented per ring, so late results of an earlier ring are ignored. */
    private var attempt = 0
    private var busy = false
    private var lastResult: String? = null

    override fun turnOn() {
        isOn = true
    }

    override fun turnOff() {
        isOn = false
        cancel()
    }

    override fun status(): String = "RING FOCUS" + (lastResult?.let { " · $it" } ?: "")

    override fun actions() = listOf(
        "How to use it" to {
            android.app.AlertDialog.Builder(activity)
                .setTitle("Ring focus")
                .setMessage("Make a ring with your thumb and index finger (like an \"OK\" sign, other fingers up), " +
                    "hold it in front of you around a student's face, and keep it still for half a second.\n\n" +
                    "Their card shows in the glasses. If they are too far away, a close-up photo is taken. " +
                    "While attendance is on, they are marked present (or put on the review list if not sure).")
                .setPositiveButton("OK", null)
                .show()
            Unit
        },
    )

    override fun onGesture(gesture: Gesture) {
        if (gesture is Gesture.Ring) focus(gesture)
    }

    override fun release() = cancel()

    private fun focus(ring: Gesture.Ring) {
        if (busy) return
        cancel()
        val thisAttempt = ++attempt
        busy = true
        diagnostics.log("focus: ring at %.2f, %.2f (radius %.2f)".format(java.util.Locale.US, ring.x, ring.y, ring.radius))
        hud.flash("◯ FOCUS", LIVE_MS)
        // 1. Live: aim recognition at the ring
        pipeline.focusAt(ring.x, ring.y, ring.radius, FOCUS_MS) { student ->
            main.post { if (attempt == thisAttempt) recognised(student, "live") }
        }
        // 2. Not recognised in time: look closer
        main.postDelayed({ if (attempt == thisAttempt && busy) lookCloser(ring, thisAttempt) }, LIVE_MS)
    }

    private fun recognised(student: Student, how: String) {
        busy = false
        val marked = attendance.markFocused(student)
        diagnostics.log("focus: recognised ${student.details.name} ($how)")
        show("${student.details.name.uppercase()} · ${student.details.groupAndRole}" + if (marked.isNotEmpty()) "  $marked" else "")
    }

    /** A full-resolution photo, searched only around the ring. */
    private fun lookCloser(ring: Gesture.Ring, thisAttempt: Int) {
        hud.flash("◯ LOOKING CLOSER…", 3000)
        val people = pipeline.mode.candidates(pipeline.students)
        camera.takeSnapshot { frame ->
            if (frame == null) {
                main.post { if (attempt == thisAttempt) failed("NO PHOTO – TRY AGAIN") }
                return@takeSnapshot
            }
            thread(name = "focus") {
                val crop = cropAround(frame, ring)
                val result = try {
                    pipeline.analyzeSnapshot(crop, people)
                } catch (e: Exception) {
                    diagnostics.log("focus: analysis failed: $e")
                    null
                } finally {
                    if (crop.bitmap !== frame.bitmap) crop.bitmap.recycle()
                    frame.bitmap.recycle()
                }
                main.post {
                    if (attempt != thisAttempt) return@post
                    val face = result?.faces?.minByOrNull {
                        hypot(it.face.box.exactCenterX() - crop.width / 2f, it.face.box.exactCenterY() - crop.height / 2f)
                    }
                    val a = face?.assignment
                    when {
                        result == null -> failed("TRY AGAIN")
                        face == null -> failed("NO FACE IN THE RING")
                        a != null && a.confident -> recognised(a.student, "closer look")
                        a != null -> {
                            busy = false
                            val review = attendance.reviewFocused(a.student, a.score, a.lookAlike)
                            diagnostics.log("focus: not sure, maybe ${a.student.details.name} (%.2f)".format(java.util.Locale.US, a.score))
                            show("NOT SURE: ${a.student.details.name.uppercase()}?" + if (review.isNotEmpty()) "  $review" else "")
                        }
                        else -> failed(if (face.issue == FaceIssue.NONE) "NOT RECOGNISED" else "NOT RECOGNISED – ${face.issue.short}")
                    }
                }
            }
        }
    }

    /**
     * The area around the ring in the full-resolution photo: a square of about four
     * ring sizes (at least 15 % of the photo's width), so the face is in it despite the
     * camera's offset from the eye. Both pictures show the same view, so fractions carry over.
     */
    private fun cropAround(frame: CameraFrame, ring: Gesture.Ring): CameraFrame {
        val side = maxOf(ring.radius * frame.height * 4f, frame.width * 0.15f).toInt().coerceAtMost(minOf(frame.width, frame.height))
        val left = (ring.x * frame.width - side / 2f).toInt().coerceIn(0, frame.width - side)
        val top = (ring.y * frame.height - side / 2f).toInt().coerceIn(0, frame.height - side)
        return CameraFrame(Bitmap.createBitmap(frame.bitmap, left, top, side, side), frame.timestampNanos)
    }

    private fun failed(message: String) {
        busy = false
        pipeline.clearFocus()
        diagnostics.log("focus: $message")
        show(message)
    }

    private fun show(text: String) {
        lastResult = text
        hud.flash("◯ $text", RESULT_MS)
        onChanged()
    }

    private fun cancel() {
        attempt++
        busy = false
        pipeline.clearFocus()
    }

    private companion object {
        /** How long the live picture gets before a closer look. */
        const val LIVE_MS = 2000L
        /** How long the ring's student stays the selected face (card shown). */
        const val FOCUS_MS = 6000L
        const val RESULT_MS = 5000L
    }
}
