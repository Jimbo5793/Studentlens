package com.jim.studentlens.recognition

import android.graphics.Rect
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.students.Student

/**
 * Keeps a confirmed name on its face for as long as that face stays in view:
 * "recognise once, then follow". IdentityDecider confirms who someone is (5
 * confident frames as the face closest to the crosshair); from then on the detector's tracking
 * id follows the face, and the name stays even when the head turns or the
 * crosshair drifts off it (as long as no other face becomes the closest).
 *
 * The name is removed when:
 *  - the face is no longer detected for longer than lostFaceGraceMs, or
 *  - a DIFFERENT face becomes the one closest to the crosshair (then that face
 *    gets confirmed).
 * It is replaced when the followed face is confidently confirmed as someone
 * else, so a tracking mix-up corrects itself.
 *
 * If the detector drops a face for a moment and finds it again with a new
 * tracking id, the name moves to the new id when its box overlaps the last
 * known box (same place, within the grace time).
 *
 * Not thread-safe: use from the pipeline's frame thread only.
 */
class NameTracker(private val config: RecognitionConfig) {

    private var student: Student? = null
    private var trackingId: Int? = null
    private var lastBox: Rect? = null
    private var lastSeenMs = 0L

    /** Tracking id of the face whose name is shown, so FaceSelector can keep choosing it. */
    val followedTrackingId: Int? get() = if (student != null) trackingId else null

    /** Who to show this frame, or null. [decision] is IdentityDecider's verdict on [primary]. */
    fun update(
        faces: List<FaceResult>,
        primary: FaceResult?,
        decision: IdentityDecider.Decision,
        nowMs: Long,
    ): Student? {
        val confirmed = decision.student
        if (confirmed != null && primary != null) {
            follow(confirmed, primary, nowMs)
            return confirmed
        }

        val current = student ?: return null
        val face = findFollowedFace(faces)
        if (face != null) {
            trackingId = face.trackingId
            lastBox = face.box
            lastSeenMs = nowMs
        } else if (nowMs - lastSeenMs > config.lostFaceGraceMs) {
            return clear()
        }

        // Another face is now the closest to the crosshair: drop this name and let them be confirmed
        if (primary != null && primary !== face) return clear()
        return current
    }

    fun clear(): Student? {
        student = null
        trackingId = null
        lastBox = null
        return null
    }

    private fun follow(confirmed: Student, face: FaceResult, nowMs: Long) {
        student = confirmed
        trackingId = face.trackingId
        lastBox = face.box
        lastSeenMs = nowMs
    }

    /** The followed face: same tracking id, or – after a brief loss – a face in the same place. */
    private fun findFollowedFace(faces: List<FaceResult>): FaceResult? {
        val id = trackingId
        if (id != null) faces.firstOrNull { it.trackingId == id }?.let { return it }
        val box = lastBox ?: return null
        return faces
            .filter { overlap(it.box, box) >= REACQUIRE_MIN_OVERLAP }
            .maxByOrNull { overlap(it.box, box) }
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
