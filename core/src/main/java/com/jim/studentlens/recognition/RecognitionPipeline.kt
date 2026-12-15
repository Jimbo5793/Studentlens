package com.jim.studentlens.recognition

import android.os.SystemClock
import android.util.Log
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.attendance.AttendanceTaker
import com.jim.studentlens.debug.FaceLogEntry
import com.jim.studentlens.debug.OcclusionMap
import com.jim.studentlens.snapshot.Box
import com.jim.studentlens.snapshot.FaceIssues
import com.jim.studentlens.snapshot.SnapshotAnalyzer
import com.jim.studentlens.snapshot.SnapshotResult
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.camera.CameraSource
import com.jim.studentlens.display.DebugInfo
import com.jim.studentlens.display.Display
import com.jim.studentlens.enrolment.CaptureOutcome
import com.jim.studentlens.enrolment.Enrolment
import com.jim.studentlens.enrolment.TemplateMaker
import com.jim.studentlens.students.Student
import java.util.Locale
import kotlin.math.abs

/**
 * The logic in the middle. For every camera frame:
 *   detect faces -> follow each face -> make templates for a few of them ->
 *   compare with the [mode]'s people -> name each face once it is confirmed ->
 *   mark attendance (strict rule) or note uncertain matches for review ->
 *   show boxes, names and the card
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
 * [stop] closes it under the same lock and sets [stopped], so a frame that is
 * still being processed finishes first, and nothing uses the matcher afterwards.
 */
class RecognitionPipeline(
    private val camera: CameraSource,
    private val matcher: FaceMatcher,
    private val display: Display,
    private val config: RecognitionConfig,
) {
    /** Which model the templates are made with (see FaceTemplate.model). */
    val modelId: String get() = matcher.modelId

    /** All enrolled people on the phone. Replaced (not modified) when the list changes. */
    @Volatile
    var students: List<Student> = emptyList()

    /** Who faces are compared with; changing it removes every name shown. */
    @Volatile
    var mode: RecognitionMode = RecognitionMode.Corridor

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

    /** Set while attendance is being taken, null otherwise. Called on the camera thread. */
    @Volatile
    var attendance: AttendanceTaker? = null

    /**
     * For the live accuracy check: receives every template made of the face at the
     * crosshair (not every frame – faces take turns). Called on the camera thread.
     */
    @Volatile
    var onPrimaryTemplate: ((FloatArray) -> Unit)? = null

    /** Receives a student with a newly learned template, to be saved. Called on the camera thread. */
    var onTemplateLearned: ((Student) -> Unit)? = null

    /**
     * Receives every frame after recognition (e.g. for hand gestures). Called on the
     * camera thread; the bitmap may be reused for the next frame, so copy what you keep.
     */
    @Volatile
    var onFrameProcessed: ((CameraFrame) -> Unit)? = null

    /** While set (heat map on): receives every face checked, as numbers only. Called on the camera thread. */
    @Volatile
    var onFaceLogged: ((FaceLogEntry) -> Unit)? = null

    /** Ring focus (see [focusAt]): where to aim instead of the crosshair, until when, and who to tell. */
    private class Focus(val x: Float, val y: Float, val radius: Float, val untilMs: Long, val onRecognised: (Student) -> Unit) {
        @Volatile var reported = false
    }

    @Volatile
    private var focus: Focus? = null

    /**
     * Ring focus: for [durationMs], the face nearest ([x], [y]) – fractions of the image,
     * the centre of the teacher's thumb-and-finger ring – is the selected face instead
     * of the one at the crosshair: checked first, boxed, its card shown. [onRecognised]
     * is called once (camera thread) when it is confidently named.
     * Faces further than about two ring sizes from the centre don't count.
     */
    fun focusAt(x: Float, y: Float, radius: Float, durationMs: Long, onRecognised: (Student) -> Unit) {
        focus = Focus(x, y, radius, SystemClock.elapsedRealtime() + durationMs, onRecognised)
    }

    fun clearFocus() {
        focus = null
    }

    /** Set by [requestOcclusionMap]: answered with the next frame that has a face at the crosshair. */
    @Volatile
    private var occlusionRequest: ((OcclusionMap?) -> Unit)? = null

    /** While non-zero, frames are tried as enrolment captures until this time. */
    @Volatile
    private var captureDeadlineMs = 0L

    private val matcherLock = Any()
    /** Set by [stop] (under [matcherLock]); from then on frames and still images are ignored. */
    private var stopped = false
    private val recognizer = MultiFaceRecognizer(config)
    private val learner = TemplateLearner(config, matcher.modelId)
    private val templateMaker = TemplateMaker(matcher.modelId, matcher::createTemplate)
    private val snapshots = SnapshotAnalyzer(matcher, config)
    private var activeMode: RecognitionMode = RecognitionMode.Corridor
    private var shownStudentId: String? = null

    fun start() {
        camera.start(::onFrame)
    }

    /**
     * Stops the camera, then closes the matcher. Waits for a frame that is being
     * processed right now, so the model is never used after it was closed.
     */
    fun stop() {
        camera.stop()
        synchronized(matcherLock) {
            if (stopped) return
            stopped = true
            matcher.close()
        }
    }

    /** Try the next frames (for up to config.captureWindowMs) as an enrolment capture. */
    fun requestCapture() {
        captureDeadlineMs = SystemClock.elapsedRealtime() + config.captureWindowMs
    }

    /**
     * Snapshot attendance: finds and recognises everyone in a high-resolution
     * photo, comparing with [candidates]. Live frames wait meanwhile (the matcher
     * can only do one thing at a time). Blocking; call off the UI thread.
     * Null if the app is closing.
     */
    fun analyzeSnapshot(frame: CameraFrame, candidates: List<Student>): SnapshotResult? = synchronized(matcherLock) {
        if (stopped) return null
        val start = SystemClock.elapsedRealtime()
        snapshots.analyze(frame, candidates, start) { SystemClock.elapsedRealtime() }.also {
            Log.i(TAG, "Snapshot ${frame.width}x${frame.height}: ${it.faces.size} faces, " +
                "${it.confident.size} confident, ${it.uncertain.size} uncertain, ${it.tookMs} ms")
        }
    }

    /**
     * Which parts of the face at the crosshair matter for recognition (see
     * OcclusionMap). [onResult] is called on the camera thread with the next frame
     * that has a face, or null if the matcher can't do this.
     */
    fun requestOcclusionMap(onResult: (OcclusionMap?) -> Unit) {
        occlusionRequest = onResult
    }

    /** Checks a still image (e.g. a gallery photo) for [target]. Blocking; call off the UI thread. */
    fun tryStillImage(frame: CameraFrame, target: Enrolment): CaptureOutcome = synchronized(matcherLock) {
        if (stopped) return CaptureOutcome.Rejected("The app is closing")
        val faces = matcher.detectFaces(frame, photo = true)
        val outcome = target.tryCapture(frame, faces, templateMaker)
        Log.i(TAG, "Still image ${frame.width}x${frame.height}: faces=${faces.size} outcome=$outcome")
        outcome
    }

    private fun onFrame(frame: CameraFrame) {
        try {
            synchronized(matcherLock) {
                if (!stopped) processFrame(frame)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Frame processing failed", e)
        }
    }

    private fun processFrame(frame: CameraFrame) {
        // Stage 1: detection
        val t0 = SystemClock.elapsedRealtime()
        val faces = matcher.detectFaces(frame)
        val t1 = SystemClock.elapsedRealtime()

        // A new mode compares with other people and another threshold: start over
        val mode = this.mode
        if (mode != activeMode) {
            activeMode = mode
            recognizer.reset(config.forMode(mode))
        }
        val enrolling = enrolment != null
        if (enrolling) recognizer.clear()

        // Stages 2 and 3: templates and matching, for a few faces per frame
        var embeddingMs = 0L
        var checked = 0
        val made = HashMap<FaceResult, FloatArray>()
        val taker = attendance
        val f = focus?.takeIf { t1 < it.untilMs }
        if (f == null) focus = null
        val aim = f?.let {
            MultiFaceRecognizer.Aim(it.x * frame.width, it.y * frame.height,
                maxDistance = maxOf(it.radius * frame.height * 2f, frame.width * 0.05f))
        }
        val result = recognizer.process(
            faces, frame.width, frame.height, t1,
            candidates = mode.candidates(students),
            skipReason = { face ->
                when {
                    enrolling -> "enrolling"
                    !isNearFrontal(face) -> "not frontal (turn %.0f°)".format(Locale.US, face.yawDegrees)
                    else -> null
                }
            },
            modelId = matcher.modelId,
            attendanceWanted = { student -> taker?.isWaiting(student.id) == true },
            aim = aim,
            makeTemplate = { face ->
                val start = SystemClock.elapsedRealtime()
                matcher.createTemplate(frame, face).also {
                    embeddingMs += SystemClock.elapsedRealtime() - start
                    checked++
                    made[face] = it
                }
            },
        )
        val t2 = SystemClock.elapsedRealtime()
        result.primary?.let { p -> made[p.face]?.let { onPrimaryTemplate?.invoke(it) } }

        if (learning) {
            for (c in result.confirmations) {
                learner.consider(c.student, c.decision, c.template, frame, c.face, t2)?.let { onTemplateLearned?.invoke(it) }
            }
        }

        // Stage 4: attendance, then show boxes, names and the card
        val shownFaces = if (taker == null) result.faces else takeAttendance(taker, result)
        val primary = result.primary?.let { p -> shownFaces[result.faces.indexOfFirst { it === p }] }
        display.showFaces(shownFaces, primary, frame.width, frame.height)
        display.showCard(primary?.student)
        val totalMs = SystemClock.elapsedRealtime() - t0
        val status = primary?.status ?: "no face"
        logCardChange(primary?.student, status, totalMs)

        handleCapture(frame, faces, primary?.face)
        if (f != null && !f.reported) primary?.student?.let { student ->
            f.reported = true
            f.onRecognised(student)
        }
        onFaceLogged?.let { log -> logFaces(log, frame, result, mode) }
        occlusionRequest?.let { request ->
            primary?.face?.let { face ->
                occlusionRequest = null
                val prepared = matcher.preparedFace(frame, face)
                request(prepared?.let { p -> OcclusionMap.compute(p) { matcher.templateOfPrepared(it)!! } })
            }
        }
        onFrameProcessed?.invoke(frame)

        val decision = result.primaryDecision
        display.showDebug(
            DebugInfo(
                faceCount = faces.size,
                yawDegrees = primary?.face?.yawDegrees,
                pitchDegrees = primary?.face?.pitchDegrees,
                sharpness = if (debugDetails) primary?.let { FaceQuality.sharpness(frame, it.face.box) } else null,
                status = status,
                bestName = decision?.best?.student?.details?.name,
                bestScore = decision?.best?.score,
                secondBestScore = decision?.secondBestScore,
                margin = decision?.margin,
                detectionMs = t1 - t0,
                embeddingMs = if (checked > 0) embeddingMs else null,
                matchingMs = if (checked > 0) t2 - t1 - embeddingMs else null,
                totalMs = totalMs,
                namedFaces = shownFaces.count { it.student != null },
                checkedFaces = checked,
            )
        )
        if (debugDetails) Log.d(
            TAG,
            "faces=${faces.size} named=${shownFaces.count { it.student != null }} checked=$checked status='$status' " +
                "best=${decision?.best?.let { "%s %.3f".format(Locale.US, it.student.details.name, it.score) } ?: "-"} " +
                "detection=${t1 - t0}ms embedding=${embeddingMs}ms total=${totalMs}ms"
        )
    }

    /**
     * Names are shown with the normal rule; only faces that also met the strict
     * attendance rule are marked present. Any other check whose best match is an
     * expected, not-yet-present student is passed on for the teacher's review.
     * Returns the faces with present = true for everyone marked present.
     */
    private fun takeAttendance(taker: AttendanceTaker, result: MultiFaceRecognizer.Result): List<TrackedFace> {
        for (face in result.faces) {
            val student = face.student ?: continue
            if (face.attendanceConfirmed && taker.isWaiting(student.id)) taker.markPresent(student)
        }
        for (check in result.checks.map { it.decision }) {
            val best = check.best ?: continue
            if (best.score < config.reviewMinScore || !taker.isWaiting(best.student.id)) continue
            val lookAlike = check.runnerUp?.takeIf { best.score - it.score < config.minMargin }?.student
            taker.noteUncertain(best.student, best.score, lookAlike)
        }
        return result.faces.map { if (it.student != null && taker.isPresent(it.student.id)) it.copy(present = true) else it }
    }

    /** One heat-map entry per face checked this frame (numbers only). */
    private fun logFaces(log: (FaceLogEntry) -> Unit, frame: CameraFrame, result: MultiFaceRecognizer.Result, mode: RecognitionMode) {
        val limits = config.forMode(mode).let { it.issueLimits(it.matchThreshold) }
        val now = System.currentTimeMillis()
        for (check in result.checks) {
            val m = FaceQuality.measure(frame, check.face)
            val d = check.decision
            val b = check.face.box
            log(
                FaceLogEntry(
                    timeMs = now, source = FaceLogEntry.Source.LIVE, snapshot = null,
                    frameWidth = frame.width, frameHeight = frame.height,
                    box = Box(b.left, b.top, b.right, b.bottom), measure = m, rollDegrees = check.face.rollDegrees,
                    bestScore = d.best?.score, margin = d.margin,
                    // A face being confirmed (agreeing n/5) or shown counts as recognised
                    issue = FaceIssues.classify(m, d.best?.score, d.margin, confident = d.status == "showing" || d.status.startsWith("agreeing"), limits),
                )
            )
        }
    }

    /** Head turn within ±recognitionMaxYawDegrees. Matchers without head angles always pass. */
    private fun isNearFrontal(face: FaceResult): Boolean {
        val yaw = face.yawDegrees ?: return true
        return abs(yaw) <= config.recognitionMaxYawDegrees
    }

    /** Logs only when the card appears, changes or disappears, so it is easy to find. */
    private fun logCardChange(shown: Student?, status: String, totalMs: Long) {
        val id = shown?.id
        if (id == shownStudentId) return
        shownStudentId = id
        if (shown != null) Log.i(TAG, "CARD SHOWN: ${shown.details.name} total=${totalMs}ms")
        else Log.i(TAG, "CARD HIDDEN: $status")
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
            session.tryCapture(frame, if (faces.size > 1) listOfNotNull(primary) else faces, templateMaker)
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
