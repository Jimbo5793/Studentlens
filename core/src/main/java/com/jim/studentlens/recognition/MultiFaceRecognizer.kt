package com.jim.studentlens.recognition

import android.graphics.Rect
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.students.Student

/** One face in view and the name on it, if any. */
data class TrackedFace(
    val face: FaceResult,
    /** The confirmed person, or null while unknown or still being confirmed. */
    val student: Student?,
    /** Why there is or isn't a name, e.g. "showing", "following", "agreeing 3/5", "not frontal". */
    val status: String,
    /** True when this person has been marked present (attendance). */
    val present: Boolean = false,
)

/**
 * Names every face in view, each one independently: "recognise once, then follow".
 *
 * Every face the detector reports is followed by its tracking id (or, after a
 * brief loss, by being in the same place). Each followed face has its own
 * IdentityDecider, so a name still needs the same evidence as before – score,
 * margin and several consecutive frames – but for every face separately.
 * Once confirmed, the name stays on the face for as long as it is in view.
 *
 * Making a template is the slow part, so at most config.maxFacesPerFrame faces
 * are checked per frame. Faces without a name go first (the one at the
 * crosshair first of all), then whichever waited longest; named faces are
 * checked again every config.recheckIntervalMs, so a mix-up corrects itself.
 *
 * One person can only be on one face: if a second face confidently matches a
 * person already named elsewhere, the stronger match keeps the name.
 *
 * Not thread-safe: use from the pipeline's frame thread only.
 */
class MultiFaceRecognizer(private var config: RecognitionConfig) {

    /** A confident decision this frame – used for learning. */
    class Confirmation(
        val student: Student,
        val face: FaceResult,
        val template: FloatArray,
        val decision: IdentityDecider.Decision,
    )

    class Result(
        val faces: List<TrackedFace>,
        /** The face closest to the crosshair (gets the card, is enrolled), or null. */
        val primary: TrackedFace?,
        /** The latest decision about the primary face, for the debug overlay. */
        val primaryDecision: IdentityDecider.Decision?,
        val confirmations: List<Confirmation>,
    )

    private inner class Track(var face: FaceResult, var lastSeenMs: Long) {
        val decider = IdentityDecider(config)
        var student: Student? = null
        /** Score of the latest confident match for [student]; decides who keeps a name when two faces claim it. */
        var score = 0f
        var lastCheckedMs = Long.MIN_VALUE
        var decision: IdentityDecider.Decision? = null
        /** Set when this face can't be checked this frame (e.g. turned away). */
        var skipReason: String? = null

        fun forget() {
            student = null
            score = 0f
            decider.noAttempt("forgotten")
        }
    }

    private val tracks = mutableListOf<Track>()
    private var lastPrimaryTrackingId: Int? = null

    /** Starts over with new settings (e.g. another mode): every name is removed. */
    fun reset(newConfig: RecognitionConfig) {
        config = newConfig
        clear()
    }

    /** Removes every name and followed face. */
    fun clear() {
        tracks.clear()
        lastPrimaryTrackingId = null
    }

    /**
     * [candidates]: the people faces may be. [skipReason] says why a face should
     * not be checked this frame (null = check it). [makeTemplate] is the slow step;
     * [modelId] names the model it uses, so only templates of that model are compared.
     */
    fun process(
        faces: List<FaceResult>,
        frameWidth: Int,
        frameHeight: Int,
        nowMs: Long,
        candidates: List<Student>,
        skipReason: (FaceResult) -> String?,
        modelId: String,
        makeTemplate: (FaceResult) -> FloatArray,
    ): Result {
        val seen = follow(faces, nowMs)

        // A named person who is no longer a candidate (deleted, other mode) loses the name
        val candidateIds = candidates.mapTo(HashSet()) { it.id }
        tracks.filter { it.student != null && it.student!!.id !in candidateIds }.forEach { it.forget() }

        val primaryFace = FaceSelector.pickPrimary(faces, frameWidth, frameHeight, config, lastPrimaryTrackingId)
        val primary = seen.firstOrNull { it.face === primaryFace }
        lastPrimaryTrackingId = primaryFace?.trackingId

        seen.forEach { it.skipReason = skipReason(it.face) }
        val toCheck = seen
            .filter { it.skipReason == null && (it.student == null || nowMs - it.lastCheckedMs >= config.recheckIntervalMs) }
            .sortedWith(compareBy<Track>({ it.student != null }, { it !== primary }, { it.lastCheckedMs }))
            .take(config.maxFacesPerFrame)

        val confirmations = mutableListOf<Confirmation>()
        for (track in toCheck) {
            val template = makeTemplate(track.face)
            val decision = track.decider.decide(StudentRanker.rank(template, candidates, modelId))
            track.lastCheckedMs = nowMs
            track.decision = decision
            val student = decision.student ?: continue
            val score = decision.best!!.score

            val other = tracks.firstOrNull { it !== track && it.student?.id == student.id }
            if (other != null) {
                if (other.score >= score) {
                    // Someone else already carries this name more convincingly
                    track.decider.noAttempt("taken")
                    track.decision = decision.copy(student = null, status = "looks like ${student.details.name} (named on another face)")
                    continue
                }
                other.forget()
            }
            track.student = student
            track.score = score
            confirmations += Confirmation(student, track.face, template, decision)
        }

        val result = seen.map { TrackedFace(it.face, it.student, statusOf(it)) }
        val primaryResult = primary?.let { p -> result[seen.indexOf(p)] }
        return Result(result, primaryResult, primary?.decision, confirmations)
    }

    /** Matches this frame's faces to followed faces; returns the followed faces that are in view now. */
    private fun follow(faces: List<FaceResult>, nowMs: Long): List<Track> {
        val unmatched = tracks.toMutableList()
        val seen = ArrayList<Track>(faces.size)
        val newFaces = mutableListOf<FaceResult>()

        for (face in faces) {
            val track = face.trackingId?.let { id -> unmatched.firstOrNull { it.face.trackingId == id } }
            if (track == null) {
                newFaces += face
                continue
            }
            unmatched -= track
            track.face = face
            track.lastSeenMs = nowMs
            seen += track
        }
        // The detector sometimes loses a face for a moment and finds it again with a new id
        for (face in newFaces) {
            val track = unmatched
                .filter { overlap(it.face.box, face.box) >= REACQUIRE_MIN_OVERLAP }
                .maxByOrNull { overlap(it.face.box, face.box) }
            if (track != null) {
                unmatched -= track
                track.face = face
                track.lastSeenMs = nowMs
                seen += track
            } else {
                seen += Track(face, nowMs).also { tracks += it }
            }
        }
        tracks.removeAll { nowMs - it.lastSeenMs > config.lostFaceGraceMs }
        return seen
    }

    private fun statusOf(t: Track): String = when {
        t.student != null && t.skipReason != null -> "following (${t.skipReason})"
        t.student != null && t.decision?.student?.id == t.student?.id -> "showing"
        t.student != null -> "following (${t.decision?.status ?: "-"})"
        else -> t.skipReason ?: t.decision?.status ?: "waiting"
    }

    /** Intersection over union of two boxes: 1 = identical, 0 = not touching. */
    private fun overlap(a: Rect, b: Rect): Float {
        val i = Rect()
        if (!i.setIntersect(a, b)) return 0f
        val inter = i.width().toFloat() * i.height()
        val union = a.width().toFloat() * a.height() + b.width().toFloat() * b.height() - inter
        return if (union > 0f) inter / union else 0f
    }

    private companion object {
        const val REACQUIRE_MIN_OVERLAP = 0.5f
    }
}
