package com.jim.studentlens.recognition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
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

    /**
     * Like [cropSquare], but first turns a sideways-tilted head upright
     * ([rollDegrees] from the detector, positive = tilted counter-clockwise), so
     * the model always sees level eyes – as in enrolment photos. A tilted face
     * would otherwise score much lower against its own templates.
     * Small tilts (under [MIN_ROLL_DEGREES]) use the plain crop.
     */
    fun cropUpright(frame: Bitmap, box: Rect, rollDegrees: Float, outputSize: Int): Bitmap {
        if (kotlin.math.abs(rollDegrees) < MIN_ROLL_DEGREES) return cropSquare(frame, box, outputSize)

        val side = max(box.width(), box.height()).toFloat()
        val scale = outputSize / side
        val matrix = Matrix().apply {
            // Move the face centre to the origin, rotate it level, scale, then centre in the output
            postTranslate(-box.exactCenterX(), -box.exactCenterY())
            postRotate(rollDegrees) // positive = clockwise on screen, undoing the counter-clockwise tilt
            postScale(scale, scale)
            postTranslate(outputSize / 2f, outputSize / 2f)
        }
        val out = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(frame, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private const val MIN_ROLL_DEGREES = 5f
}
