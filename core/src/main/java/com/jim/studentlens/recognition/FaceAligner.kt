package com.jim.studentlens.recognition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint

/**
 * Cuts out a face so that its eyes, nose and mouth corners land on the same
 * pixels every time – the way MobileFaceNet's training faces were prepared.
 *
 * The five landmarks are moved onto [REFERENCE] (the standard 112x112 "ArcFace"
 * positions) with a similarity transform: rotation, one scale and a shift. It
 * keeps the face's proportions (no stretching), and the rotation also levels a
 * tilted head, so this replaces FaceCropper.cropUpright.
 */
object FaceAligner {

    /** Where the five points belong in a 112x112 face image, in FaceLandmarks.points() order. */
    val REFERENCE = listOf(
        Point(38.2946f, 51.6963f), // eye on the left of the image
        Point(73.5318f, 51.5014f), // eye on the right of the image
        Point(56.0252f, 71.7366f), // nose
        Point(41.5493f, 92.3655f), // mouth corner on the left of the image
        Point(70.7299f, 92.2041f), // mouth corner on the right of the image
    )

    /** The transform from frame pixels to the [outputSize] face image. */
    fun transformFor(landmarks: FaceLandmarks, outputSize: Int): SimilarityTransform {
        val scale = outputSize / 112f
        return SimilarityTransform.fit(landmarks.points(), REFERENCE.map { Point(it.x * scale, it.y * scale) })
    }

    fun align(frame: Bitmap, landmarks: FaceLandmarks, outputSize: Int): Bitmap {
        val t = transformFor(landmarks, outputSize)
        val matrix = Matrix().apply {
            setValues(floatArrayOf(
                t.a, -t.b, t.tx,
                t.b, t.a, t.ty,
                0f, 0f, 1f,
            ))
        }
        val out = Bitmap.createBitmap(outputSize, outputSize, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(frame, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }
}
