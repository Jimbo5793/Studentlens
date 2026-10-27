package com.jim.studentlens.recognition

import kotlin.math.hypot

/**
 * Chooses the one face to recognise when several are in view: the face the
 * teacher is most likely looking at, i.e. a large face near the image centre.
 *
 * score = area x (1 - distance from centre / half the image diagonal)
 * A face at the centre keeps its full area as score; a face in a corner gets ~0.
 */
object FaceSelector {

    fun pickPrimary(faces: List<FaceResult>, frameWidth: Int, frameHeight: Int): FaceResult? {
        val cx = frameWidth / 2f
        val cy = frameHeight / 2f
        val halfDiagonal = hypot(cx, cy)

        return faces.maxByOrNull { face ->
            val area = face.box.width().toFloat() * face.box.height()
            val distance = hypot(face.box.exactCenterX() - cx, face.box.exactCenterY() - cy)
            area * (1f - distance / halfDiagonal)
        }
    }
}
