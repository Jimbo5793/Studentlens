package com.jim.studentlens.recognition

import com.jim.studentlens.RecognitionConfig
import kotlin.math.hypot
import kotlin.math.max

/**
 * Chooses the one face to recognise when several are in view: the face
 * closest to the crosshair in the middle of the camera image. Other faces are
 * still detected (and drawn) but never named.
 *
 * Distance is measured from the crosshair to the nearest edge of each face box
 * (0 when the crosshair is on the face), so a big face nearby isn't beaten by
 * a small face whose centre happens to be closer.
 *
 * To stop the choice flickering between two neighbouring faces, the face
 * already being followed or confirmed ([preferredTrackingId]) stays chosen
 * unless another face is clearly closer: the crosshair is on that other face,
 * or it is closer by more than config.crosshairSwitchMargin of the followed
 * face's width.
 */
object FaceSelector {

    fun pickPrimary(
        faces: List<FaceResult>,
        frameWidth: Int,
        frameHeight: Int,
        config: RecognitionConfig,
        preferredTrackingId: Int? = null,
    ): FaceResult? {
        val cx = frameWidth / 2f
        val cy = frameHeight / 2f
        val closest = faces.minByOrNull { distance(it, cx, cy) } ?: return null

        val preferred = preferredTrackingId?.let { id -> faces.firstOrNull { it.trackingId == id } }
            ?: return closest
        if (preferred === closest) return preferred

        val onOther = distance(closest, cx, cy) == 0f
        val clearlyCloser = distance(preferred, cx, cy) - distance(closest, cx, cy) >
            config.crosshairSwitchMargin * preferred.box.width()
        return if (onOther || clearlyCloser) closest else preferred
    }

    /**
     * Ring focus: the face nearest ([x], [y]) – the centre of the teacher's ring –
     * if its box is within [maxDistance] pixels of it, else null.
     */
    fun nearest(faces: List<FaceResult>, x: Float, y: Float, maxDistance: Float): FaceResult? =
        faces.minByOrNull { distance(it, x, y) }?.takeIf { distance(it, x, y) <= maxDistance }

    /** Distance from (cx, cy) to the face box; 0 if the point is inside it. */
    private fun distance(face: FaceResult, cx: Float, cy: Float): Float {
        val b = face.box
        val dx = max(max(b.left - cx, cx - b.right), 0f)
        val dy = max(max(b.top - cy, cy - b.bottom), 0f)
        return hypot(dx, dy)
    }
}
