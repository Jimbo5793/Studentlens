package com.jim.studentlens.recognition

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.cos
import kotlin.math.sin

/** The image side of alignment: draws coloured dots where the landmarks are and checks where they end up. */
@RunWith(AndroidJUnit4::class)
class FaceAlignerTest {

    private val colours = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW, Color.MAGENTA)

    /** A 400x300 picture with a dot per landmark: the reference face, 2.5x larger, tilted 25°, shifted. */
    private fun picture(): Pair<Bitmap, FaceLandmarks> {
        val angle = Math.toRadians(25.0)
        val points = FaceAligner.REFERENCE.map {
            val x = it.x * 2.5f
            val y = it.y * 2.5f
            Point((x * cos(angle) - y * sin(angle)).toFloat() + 180f, (x * sin(angle) + y * cos(angle)).toFloat() + 10f)
        }
        val bitmap = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLACK)
        points.forEachIndexed { i, p -> canvas.drawCircle(p.x, p.y, 8f, Paint().apply { color = colours[i] }) }
        return bitmap to FaceLandmarks(points[0], points[1], points[2], points[3], points[4])
    }

    @Test
    fun eachLandmarkEndsUpAtItsReferencePosition() {
        val (bitmap, landmarks) = picture()
        val face = FaceAligner.align(bitmap, landmarks, 112)
        assertEquals(112, face.width)
        FaceAligner.REFERENCE.forEachIndexed { i, ref ->
            assertEquals("landmark $i", colours[i], face.getPixel(ref.x.toInt(), ref.y.toInt()))
        }
    }
}
