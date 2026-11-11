package com.jim.studentlens.display

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/**
 * The aiming mark shared by the phone screen and the glasses: a small dot.
 * The face closest to it is the one that gets recognised (see FaceSelector).
 * A thin dark outline keeps it visible on bright backgrounds on the phone;
 * in the glasses, dark is see-through, so only the green dot shows.
 */
object Crosshair {

    private val outline = Paint().apply {
        color = Color.argb(160, 0, 0, 0)
        style = Paint.Style.FILL
        isAntiAlias = true
    }

    /** [radius] of the dot in pixels; [paint] gives its colour. */
    fun draw(canvas: Canvas, cx: Float, cy: Float, radius: Float, paint: Paint) {
        canvas.drawCircle(cx, cy, radius * 1.5f, outline)
        val previous = paint.style
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, radius, paint)
        paint.style = previous
    }
}
