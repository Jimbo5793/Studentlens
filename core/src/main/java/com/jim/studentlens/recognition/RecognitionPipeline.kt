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
 *   detect faces -> pick the face closest to the crosshair -> (if near-frontal) create its
 *   template -> rank enrolled students -> IdentityDecider -> show card or nothing
 *
 * It only knows the three interfaces, never the concrete classes, so the same
 * pipeline runs unchanged with the phone or glasses camera and any display.
 * Per-stage timing is measured here.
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

    /** When true, confidently recognised faces are learned (see TemplateLearner). */
    @Volatile
    var learning = true

    /**
     * When false (debug overlay off), work that only the debug overlay needs is
     * skipped every frame: measuring sharpness and the per-frame system log line.
     */
    @Volatile
    var debugDetails = false

    /** Receives a student with a newly learned template, to be saved. Called on the camera thread. */
    var onTemplateLearned: ((Student) -> Unit)? = null

    /** While non-zero, frames are tried as enrolment captures until this time. */
    @Volatile
    private var captureDeadlineMs = 0L

    private val matcherLock = Any()
    private val decider = IdentityDecider(config)
    private val learner = TemplateLearner(config)
    private val nameTracker = NameTracker(config)
    private var lastPrimaryTrackingId: Int? = null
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

        // Stick with the face whose name is shown, or else the one being confirmed
        val preferred = nameTracker.followedTrackingId ?: lastPrimaryTrackingId
        val primary = FaceSelector.pickPrimary(faces, frame.width, frame.height, config, preferred)
        // A different face is now chosen: its 5-frame confirmation starts from zero
        if (primary?.trackingId != lastPrimaryTrackingId) decider.noAttempt("switched face")
        lastPrimaryTrackingId = primary?.trackingId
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
                val shown = result.student
                if (learning && shown != null) {
                    learner.consider(shown, result, template, frame, primary, t3)?.let { onTemplateLearned?.invoke(it) }
                }
                embeddingMs = t2 - t1
                matchingMs = t3 - t2
                result
            }
        }

        // Stage 4: show the card (or nothing). A confirmed name stays while its face is in view.
        val shownStudent = if (enrolment != null) nameTracker.clear()
        else nameTracker.update(faces, primary, decision, SystemClock.elapsedRealtime())
        val status = if (shownStudent != null && decision.student == null) "following (${decision.status})" else decision.status
        display.showCard(shownStudent)
        val totalMs = SystemClock.elapsedRealtime() - t0
        logCardChange(shownStudent, decision, status, totalMs)

        handleCapture(frame, faces, primary)

        display.showDebug(
            DebugInfo(
                faceCount = faces.size,
                yawDegrees = primary?.yawDegrees,
                pitchDegrees = primary?.pitchDegrees,
                sharpness = if (debugDetails) primary?.let { FaceQuality.sharpness(frame, it.box) } else null,
                status = status,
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
        if (debugDetails) Log.d(
            TAG,
            "faces=${faces.size} status='$status' " +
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
    private fun logCardChange(shown: Student?, decision: IdentityDecider.Decision, status: String, totalMs: Long) {
        val id = shown?.id
        if (id == shownStudentId) return
        shownStudentId = id
        if (shown != null) {
            Log.i(TAG, "CARD SHOWN: ${shown.details.name} score=%.3f margin=%.3f total=${totalMs}ms"
                .format(decision.best?.score, decision.margin))
        } else {
            Log.i(TAG, "CARD HIDDEN: $status")
        }
    }

    /**
     * If a capture was requested, test this frame; report on success or when time is up.
     * With several people in view, only the face closest to the crosshair is enrolled.
     */
    private fun handleCapture(frame: CameraFrame, faces: List<FaceResult>, primary: FaceResult?) {
        val session = enrolment ?: return
        if (captureDeadlineMs == 0L) return

        val outcome = if (faces.size > 1 && primary == null) {
            CaptureOutcome.Rejected("Several faces in view – put the crosshair on the student's face")
        } else {
            session.tryCapture(frame, if (faces.size > 1) listOfNotNull(primary) else faces, matcher::createTemplate)
        }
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
