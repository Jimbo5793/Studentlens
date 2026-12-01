package com.jim.studentlens.display

import android.graphics.Canvas
import android.graphics.Paint
import com.jim.studentlens.recognition.TrackedFace

/**
 * The name drawn on a face's box, shared by the phone screen and the glasses:
 * above the box (or inside its top edge when the box touches the top), with a
 * ✓ in front once the person is marked present.
 */
object FaceLabel {

    fun text(face: TrackedFace): String? {
        val name = face.student?.details?.name ?: return null
        return if (face.present) "✓ $name" else name
    }

    /** [paint] must have textAlign CENTER and its text size set. */
    fun draw(canvas: Canvas, face: TrackedFace, left: Float, top: Float, right: Float, paint: Paint) {
        val text = text(face) ?: return
        val gap = paint.textSize * 0.3f
        val above = top - gap
        val y = if (above - paint.textSize >= 0f) above else top + paint.textSize + gap
        canvas.drawText(text, (left + right) / 2f, y, paint)
    }
}
