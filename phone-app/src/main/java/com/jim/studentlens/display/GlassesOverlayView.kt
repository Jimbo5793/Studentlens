package com.jim.studentlens.display

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import com.jim.studentlens.recognition.TrackedFace
import kotlin.math.max

/**
 * What the teacher sees in the glasses: face boxes with names (✓ once marked
 * present), the crosshair, the card of the face at the crosshair below it, and
 * an optional status line at the top (e.g. the attendance count). Black is
 * see-through, so everything else is clear.
 *
 * Camera-frame coordinates are mapped onto the display by scaling the frame to
 * fill it (like the phone preview), then applying [setAlignment]'s zoom and
 * offsets. Those line the boxes up with the real faces seen through the
 * lenses: the camera sits beside the eyes and sees a wider view than the
 * display covers. (Because of that offset, alignment is exact only at about
 * the distance it was set at.) The crosshair is the camera-image centre under
 * the same mapping, so it always marks the spot FaceSelector uses.
 *
 * Boxes disappear on their own if no new frame arrives for [STALE_MS]
 * (camera switched or unplugged), so stale boxes never hang in view.
 * Call the setters on the main thread.
 */
class GlassesOverlayView(context: Context) : View(context) {

    private val green = Color.rgb(0, 255, 102)

    private val primaryPaint = Paint().apply {
        color = green
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val otherPaint = Paint().apply {
        color = Color.argb(120, 0, 255, 102)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val crosshairPaint = Paint().apply {
        color = green
        style = Paint.Style.STROKE
        strokeWidth = 3f
        isAntiAlias = true
    }
    private val namePaint = Paint().apply {
        color = green
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }
    private val detailPaint = Paint().apply {
        color = green
        typeface = Typeface.MONOSPACE
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }

    private val labelPaint = Paint().apply {
        color = green
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }
    private val statusPaint = Paint().apply {
        color = green
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }

    private var faces: List<TrackedFace> = emptyList()
    private var primary: TrackedFace? = null
    private var statusLine: String? = null
    private var frameWidth = 0
    private var frameHeight = 0
    private var facesTimeMs = 0L

    private var zoom = 1f
    private var offsetX = 0f
    private var offsetY = 0f

    private var cardName: String? = null
    private var cardDetails: String? = null

    init {
        setBackgroundColor(Color.BLACK)
    }

    fun setFaces(faces: List<TrackedFace>, primary: TrackedFace?, frameWidth: Int, frameHeight: Int) {
        this.faces = faces
        this.primary = primary
        this.frameWidth = frameWidth
        this.frameHeight = frameHeight
        facesTimeMs = SystemClock.elapsedRealtime()
        invalidate()
        postInvalidateDelayed(STALE_MS + 50) // clears the boxes if no newer frame comes
    }

    /** [offsetX]/[offsetY] are fractions of the display width / height (+ = right / down). */
    fun setAlignment(zoom: Float, offsetX: Float, offsetY: Float) {
        this.zoom = zoom
        this.offsetX = offsetX
        this.offsetY = offsetY
        invalidate()
    }

    /** Null hides the line. */
    fun setStatusLine(text: String?) {
        statusLine = text
        invalidate()
    }

    /** Null hides the card. */
    fun setCard(name: String?, details: String?) {
        cardName = name
        cardDetails = details
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // Before the first frame, assume the camera centre is the display centre
        var crossX = w / 2f + offsetX * w
        var crossY = h / 2f + offsetY * h

        if (frameWidth > 0 && frameHeight > 0) {
            val scale = max(w / frameWidth, h / frameHeight) * zoom
            val left = (w - frameWidth * scale) / 2f + offsetX * w
            val top = (h - frameHeight * scale) / 2f + offsetY * h
            crossX = frameWidth / 2f * scale + left
            crossY = frameHeight / 2f * scale + top

            if (SystemClock.elapsedRealtime() - facesTimeMs <= STALE_MS) {
                labelPaint.textSize = h * 0.05f
                for (tracked in faces) {
                    val b = tracked.face.box
                    val l = b.left * scale + left
                    val t = b.top * scale + top
                    val r = b.right * scale + left
                    canvas.drawRect(l, t, r, b.bottom * scale + top, if (tracked === primary) primaryPaint else otherPaint)
                    FaceLabel.draw(canvas, tracked, l, t, r, labelPaint)
                }
            }
        }

        Crosshair.draw(canvas, crossX, crossY, radius = h * 0.01f, paint = crosshairPaint)

        statusLine?.let {
            statusPaint.textSize = h * 0.05f
            canvas.drawText(it, w / 2f, h * 0.08f, statusPaint)
        }

        val name = cardName ?: return
        namePaint.textSize = h * 0.075f
        detailPaint.textSize = h * 0.05f
        val nameY = h * 0.82f
        canvas.drawText(name, w / 2f, nameY, namePaint)
        cardDetails?.let { canvas.drawText(it, w / 2f, nameY + detailPaint.textSize * 1.4f, detailPaint) }
    }

    private companion object {
        const val STALE_MS = 500L
    }
}
