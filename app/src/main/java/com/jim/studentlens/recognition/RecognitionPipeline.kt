package com.jim.studentlens.recognition

import android.os.SystemClock
import android.util.Log
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.camera.CameraSource
import com.jim.studentlens.display.DebugInfo
import com.jim.studentlens.display.Display
import com.jim.studentlens.enrolment.CaptureOutcome
import com.jim.studentlens.enrolment.Enrolment
import com.jim.studentlens.students.Student
import kotlin.math.abs

/**
 * The logic in the middle. For every camera frame:
 *   detect faces -> pick the primary face -> (if near-frontal) create its
 *   template -> rank enrolled students -> IdentityDecider -> show card or nothing
 *
 * It only knows the three interfaces, never the concrete classes, so the same
 * pipeline will run unchanged with the video-file source, the glasses camera,
 * the Rokid matcher or the glasses HUD. Per-stage timing is measured here.
 *
 * During enrolment it also hands frames to the [Enrolment] when the user has
 * pressed Capture, and it checks still photos (gallery) with the same matcher.
 *
 * The matcher is not thread-safe (TensorFlow Lite's Interpreter may only be
 * used by one thread at a time), so every use of it holds [matcherLock].
 */
class RecognitionPipeline(
    private val camera: CameraSource,
    private val matcher: FaceMatcher,
    private val display: Display,
    private val config: RecognitionConfig,
) {
    /** The enrolled students to recognise. Replaced (not modified) when the list changes. */
    @Volatile
    var students: List<Student> = emptyList()

    /** Set while a camera enrolment is in progress, null otherwise. Recognition pauses meanwhile. */
    @Volatile
    var enrolment: Enrolment? = null

    /** Receives the result of [requestCapture]. Called on the camera thread. */
    var onCaptureOutcome: ((CaptureOutcome) -> Unit)? = null

    /** While non-zero, frames are tried as enrolment captures until this time. */
    @Volatile
    private var captureDeadlineMs = 0L

    private val matcherLock = Any()
    private val decider = IdentityDecider(config)
    private var shownStudentId: String? = null

    fun start() {
        camera.start(::onFrame)
    }

    fun stop() {
        camera.stop()
        matcher.close()
    }

    /** Try the next frames (for up to config.captureWindowMs) as an enrolment capture. */
    fun requestCapture() {
        captureDeadlineMs = SystemClock.elapsedRealtime() + config.captureWindowMs
    }

    /** Checks a still image (e.g. a gallery photo) for [target]. Blocking; call off the UI thread. */
    fun tryStillImage(frame: CameraFrame, target: Enrolment): CaptureOutcome = synchronized(matcherLock) {
        val faces = matcher.detectFaces(frame)
        val outcome = target.tryCapture(frame, faces, matcher::createTemplate)
        Log.i(TAG, "Still image ${frame.width}x${frame.height}: faces=${faces.size} outcome=$outcome")
        outcome
    }

    private fun onFrame(frame: CameraFrame) {
        try {
            synchronized(matcherLock) { processFrame(frame) }
        } catch (e: Exception) {
            Log.e(TAG, "Frame processing failed", e)
        }
    }

    private fun processFrame(frame: CameraFrame) {
        // Stage 1: detection
        val t0 = SystemClock.elapsedRealtime()
        val faces = matcher.detectFaces(frame)
        val t1 = SystemClock.elapsedRealtime()

        val primary = FaceSelector.pickPrimary(faces, frame.width, frame.height)
        display.showFaces(faces, primary, frame.width, frame.height)

        // Stages 2 and 3: embedding and matching, only when it makes sense to try
        var embeddingMs: Long? = null
        var matchingMs: Long? = null
        val decision = when {
            primary == null -> decider.noAttempt("no face")
            enrolment != null -> decider.noAttempt("enrolling")
            !isNearFrontal(primary) -> decider.noAttempt("not frontal (turn %.0f°)".format(primary.yawDegrees))
            else -> {
                val template = matcher.createTemplate(frame, primary)
                val t2 = SystemClock.elapsedRealtime()
                val candidates = StudentRanker.rank(template, students)
                val result = decider.decide(candidates)
                val t3 = SystemClock.elapsedRealtime()
                embeddingMs = t2 - t1
                matchingMs = t3 - t2
                result
            }
        }

        // Stage 4: show the card (or nothing)
        display.showCard(decision.student)
        val totalMs = SystemClock.elapsedRealtime() - t0
        logCardChange(decision, totalMs)

        handleCapture(frame, faces)

        display.showDebug(
            DebugInfo(
                faceCount = faces.size,
                yawDegrees = primary?.yawDegrees,
                pitchDegrees = primary?.pitchDegrees,
                sharpness = primary?.let { FaceQuality.sharpness(frame, it.box) },
                status = decision.status,
                bestName = decision.best?.student?.details?.name,
                bestScore = decision.best?.score,
                secondBestScore = decision.secondBestScore,
                margin = decision.margin,
                detectionMs = t1 - t0,
                embeddingMs = embeddingMs,
                matchingMs = matchingMs,
                totalMs = totalMs,
            )
        )
        Log.d(
            TAG,
            "faces=${faces.size} status='${decision.status}' " +
                "best=${decision.best?.let { "%s %.3f".format(it.student.details.name, it.score) } ?: "-"} " +
                "second=${decision.secondBestScore?.let { "%.3f".format(it) } ?: "-"} " +
                "detection=${t1 - t0}ms embedding=${embeddingMs ?: "-"}ms matching=${matchingMs ?: "-"}ms total=${totalMs}ms"
        )
    }

    /** Head turn within ±recognitionMaxYawDegrees. Matchers without head angles always pass. */
    private fun isNearFrontal(face: FaceResult): Boolean {
        val yaw = face.yawDegrees ?: return true
        return abs(yaw) <= config.recognitionMaxYawDegrees
    }

    /** Logs only when the card appears, changes or disappears, so it is easy to find. */
    private fun logCardChange(decision: IdentityDecider.Decision, totalMs: Long) {
        val id = decision.student?.id
        if (id == shownStudentId) return
        shownStudentId = id
        if (decision.student != null) {
            Log.i(TAG, "CARD SHOWN: ${decision.student.details.name} score=%.3f margin=%.3f total=${totalMs}ms"
                .format(decision.best?.score, decision.margin))
        } else {
            Log.i(TAG, "CARD HIDDEN: ${decision.status}")
        }
    }

    /** If a capture was requested, test this frame; report on success or when time is up. */
    private fun handleCapture(frame: CameraFrame, faces: List<FaceResult>) {
        val session = enrolment ?: return
        if (captureDeadlineMs == 0L) return

        val outcome = session.tryCapture(frame, faces, matcher::createTemplate)
        val timeIsUp = SystemClock.elapsedRealtime() >= captureDeadlineMs
        if (outcome is CaptureOutcome.Accepted || timeIsUp) {
            captureDeadlineMs = 0L
            Log.i(TAG, "Capture outcome: $outcome")
            onCaptureOutcome?.invoke(outcome)
        }
    }

    private companion object {
        const val TAG = "StudentLens"
    }
}
