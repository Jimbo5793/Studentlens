package com.jim.studentlens.recognition

import android.graphics.Bitmap
import android.graphics.Rect
import kotlin.math.max

/**
 * Cuts the face out of the frame as a square and scales it to the model's
 * input size (112x112 for MobileFaceNet).
 *
 * A square is used because the model expects a square image; taking a square
 * around the box centre avoids stretching the face. The square is clamped to
 * the frame so a face at the edge of the image does not crash the crop.
 */
object FaceCropper {

    fun cropSquare(frame: Bitmap, box: Rect, outputSize: Int): Bitmap {
        val side = max(box.width(), box.height())
            .coerceAtMost(minOf(frame.width, frame.height))
        val left = (box.centerX() - side / 2).coerceIn(0, frame.width - side)
        val top = (box.centerY() - side / 2).coerceIn(0, frame.height - side)

        val square = Bitmap.createBitmap(frame, left, top, side, side)
        return Bitmap.createScaledBitmap(square, outputSize, outputSize, true)
    }
}
