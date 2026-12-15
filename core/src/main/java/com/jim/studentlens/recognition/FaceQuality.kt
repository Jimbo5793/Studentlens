package com.jim.studentlens.recognition

import android.graphics.Bitmap
import android.graphics.Rect
import com.jim.studentlens.camera.CameraFrame

/** Image-quality measurements used to reject bad enrolment captures. */
object FaceQuality {

    /** Faces are compared at this size, the same size the model sees. */
    private const val SIZE = 112

    /**
     * Sharpness of the face = variance of the Laplacian.
     *
     * The Laplacian measures how fast brightness changes at each pixel, so it is
     * large at sharp edges (eyes, eyebrows, hair line). Blur smooths edges, so all
     * values get small and similar -> low variance. Measured on the 112x112 crop,
     * i.e. on what the model actually sees.
     */
    fun sharpness(frame: CameraFrame, box: Rect): Float {
        val face = FaceCropper.cropSquare(frame.bitmap, box, SIZE)
        val pixels = IntArray(SIZE * SIZE)
        face.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)

        val gray = FloatArray(pixels.size) { i ->
            val p = pixels[i]
            0.299f * ((p shr 16) and 0xFF) + 0.587f * ((p shr 8) and 0xFF) + 0.114f * (p and 0xFF)
        }

        var sum = 0.0
        var sumOfSquares = 0.0
        var count = 0
        for (y in 1 until SIZE - 1) {
            for (x in 1 until SIZE - 1) {
                val i = y * SIZE + x
                val laplacian = gray[i - 1] + gray[i + 1] + gray[i - SIZE] + gray[i + SIZE] - 4 * gray[i]
                sum += laplacian
                sumOfSquares += laplacian * laplacian
                count++
            }
        }
        val mean = sum / count
        return (sumOfSquares / count - mean * mean).toFloat()
    }

    /**
     * Everything the heat map needs about one face, numbers only (see FaceMeasure):
     * size, brightness and contrast (mean / standard deviation of the grey levels)
     * and sharpness, all measured on the 112x112 crop the model sees.
     */
    fun measure(frame: CameraFrame, face: FaceResult): com.jim.studentlens.snapshot.FaceMeasure {
        val crop = FaceCropper.cropSquare(frame.bitmap, clampTo(frame, face.box), SIZE)
        val pixels = IntArray(SIZE * SIZE)
        crop.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        val gray = FloatArray(pixels.size) { i ->
            val p = pixels[i]
            0.299f * ((p shr 16) and 0xFF) + 0.587f * ((p shr 8) and 0xFF) + 0.114f * (p and 0xFF)
        }
        val mean = gray.average()
        val std = kotlin.math.sqrt(gray.fold(0.0) { s, g -> s + (g - mean) * (g - mean) } / gray.size)
        return com.jim.studentlens.snapshot.FaceMeasure(
            sizePx = face.box.width(),
            brightness = mean.toFloat(),
            contrast = std.toFloat(),
            sharpness = laplacianVariance(gray),
            yawDegrees = face.yawDegrees,
            pitchDegrees = face.pitchDegrees,
            hasLandmarks = face.landmarks != null,
            clipped = isClipped(frame, face.box),
        )
    }

    private fun clampTo(frame: CameraFrame, box: Rect): Rect {
        val r = Rect(box)
        if (!r.intersect(0, 0, frame.width, frame.height) || r.width() < 2 || r.height() < 2) return Rect(0, 0, 2, 2)
        return r
    }

    private fun laplacianVariance(gray: FloatArray): Float {
        var sum = 0.0
        var sumOfSquares = 0.0
        var count = 0
        for (y in 1 until SIZE - 1) {
            for (x in 1 until SIZE - 1) {
                val i = y * SIZE + x
                val laplacian = gray[i - 1] + gray[i + 1] + gray[i - SIZE] + gray[i + SIZE] - 4 * gray[i]
                sum += laplacian
                sumOfSquares += laplacian * laplacian
                count++
            }
        }
        val m = sum / count
        return (sumOfSquares / count - m * m).toFloat()
    }

    /** True if the face box is cut off by an edge of the frame. */
    fun isClipped(frame: CameraFrame, box: Rect): Boolean =
        box.left < 0 || box.top < 0 || box.right > frame.width || box.bottom > frame.height
}
