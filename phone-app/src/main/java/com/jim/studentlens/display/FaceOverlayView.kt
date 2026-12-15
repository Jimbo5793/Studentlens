package com.jim.studentlens.display

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.graphics.Typeface
import com.jim.studentlens.recognition.TrackedFace
import kotlin.math.max
import kotlin.math.min

/**
 * Transparent view that sits on top of the camera preview and draws a
 * rectangle around each detected face – thick bright green for the primary
 * face (the one closest to the crosshair), thin dim green for the others –
 * with the person's name above it once they are recognised (✓ when present). The crosshair marks the image centre, which FILL_CENTER keeps at the
 * centre of the view.
 *
 * Face boxes are in camera-frame pixels, but the preview is scaled to fill the
 * screen (PreviewView's default "FILL_CENTER": scale up until both sides are
 * covered, then crop the overflow equally on both sides). We apply the same
 * scale and offset to the boxes so they land on the faces.
 *
 * The front-camera preview is shown mirrored (like a mirror), while the
 * analysis frames are not, so with [mirrored] the boxes are flipped left-right.
 */
class FaceOverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    private val primaryPaint = Paint().apply {
        color = Color.rgb(0, 255, 102)
        style = Paint.Style.STROKE
        strokeWidth = 8f
    }
    private val otherPaint = Paint().apply {
        color = Color.argb(140, 0, 255, 102)
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }

    private val crosshairPaint = Paint().apply {
        color = Color.rgb(0, 255, 102)
        style = Paint.Style.STROKE
        strokeWidth = 4f
        isAntiAlias = true
    }

    private val labelPaint = Paint().apply {
        color = Color.rgb(0, 255, 102)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        setShadowLayer(4f, 0f, 0f, Color.BLACK) // readable on bright backgrounds
    }

    var mirrored = false

    private var faces: List<TrackedFace> = emptyList()
    private var primary: TrackedFace? = null
    private var frameWidth = 1
    private var frameHeight = 1

    /**
     * True: the camera image is fitted inside the view (the glasses camera's preview);
     * false: it fills the view, cropped (PreviewView's FILL_CENTER, the phone cameras).
     */
    var fit = false

    fun setFaces(faces: List<TrackedFace>, primary: TrackedFace?, frameWidth: Int, frameHeight: Int) {
        this.faces = faces
        this.primary = primary
        this.frameWidth = frameWidth
        this.frameHeight = frameHeight
        invalidate() // ask Android to call onDraw again
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val scale = if (fit) min(width.toFloat() / frameWidth, height.toFloat() / frameHeight)
        else max(width.toFloat() / frameWidth, height.toFloat() / frameHeight)
        val offsetX = (width - frameWidth * scale) / 2f
        val offsetY = (height - frameHeight * scale) / 2f

        Crosshair.draw(canvas, width / 2f, height / 2f, radius = width * 0.012f, paint = crosshairPaint)

        labelPaint.textSize = width * 0.04f
        for (tracked in faces) {
            val b = tracked.face.box
            var left = b.left * scale + offsetX
            var right = b.right * scale + offsetX
            if (mirrored) {
                val mirroredLeft = width - right
                right = width - left
                left = mirroredLeft
            }
            val rect = RectF(left, b.top * scale + offsetY, right, b.bottom * scale + offsetY)
            canvas.drawRect(rect, if (tracked === primary) primaryPaint else otherPaint)
            FaceLabel.draw(canvas, tracked, rect.left, rect.top, rect.right, labelPaint)
        }
    }
}
