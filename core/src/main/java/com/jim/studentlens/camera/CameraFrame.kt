package com.jim.studentlens.camera

import android.graphics.Bitmap
import android.graphics.Matrix

/**
 * One image, already rotated upright, as delivered by any CameraSource.
 * Using a plain Bitmap keeps the recognition code independent of CameraX –
 * a gallery photo can be wrapped as a CameraFrame too.
 */
data class CameraFrame(
    val bitmap: Bitmap,
    val timestampNanos: Long,
) {
    val width: Int get() = bitmap.width
    val height: Int get() = bitmap.height

    /** The same frame flipped left-right (the accuracy check compares a mirrored enrolment template). */
    fun mirrored(): CameraFrame {
        val flip = Matrix().apply { preScale(-1f, 1f) }
        return CameraFrame(Bitmap.createBitmap(bitmap, 0, 0, width, height, flip, false), timestampNanos)
    }
}
