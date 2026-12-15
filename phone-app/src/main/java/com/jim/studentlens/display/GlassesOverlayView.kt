package com.jim.studentlens.display

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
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
 * Areas for the modes, from top to bottom (so they never cover each other):
 *  - status line (attendance count) and a short flash message ("SNAPSHOT 3 · +2")
 *  - panel: the teleprompter's text, under the status line
 *  - markers: dashed boxes with a reason ("DARK", "FAR") on faces a snapshot had trouble with
 *  - subtitles: live translation at the very bottom; the card moves up while they show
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

    private val dimPaint = Paint().apply {
        color = Color.argb(170, 0, 255, 102)
        typeface = Typeface.MONOSPACE
        isAntiAlias = true
    }
    private val panelPaint = Paint().apply {
        color = green
        typeface = Typeface.MONOSPACE
        isAntiAlias = true
    }
    private val subtitlePaint = Paint().apply {
        color = green
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }
    private val markerPaint = Paint().apply {
        color = green
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(12f, 8f), 0f)
    }
    private val markerLabelPaint = Paint().apply {
        color = green
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
    }

    /** A face a snapshot had trouble with: its box (in the snapshot's pixels) and the reason. */
    class Marker(val box: Rect, val label: String)

    private var panelHeader: String? = null
    private var panelLines: List<String> = emptyList()
    private var panelScroll = 0

    /** How many lines the panel's text can scroll (known after drawing; 0 = it all fits). */
    var panelMaxScroll = 0
        private set
    private var subtitles: List<String> = emptyList()
    private var markers: List<Marker> = emptyList()
    private var markerFrameW = 0
    private var markerFrameH = 0
    private var markersUntilMs = 0L
    private var flashText: String? = null
    private var flashUntilMs = 0L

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

    /**
     * The panel under the status line (the teleprompter). [lines] are wrapped to
     * the width; [scroll] = wrapped lines to skip from the top. Null header and
     * no lines hide it.
     */
    fun setPanel(header: String?, lines: List<String>, scroll: Int) {
        panelHeader = header
        panelLines = lines
        panelScroll = scroll
        invalidate()
    }

    /** Subtitles at the very bottom, oldest first; empty hides them. */
    fun setSubtitles(lines: List<String>) {
        subtitles = lines
        invalidate()
    }

    /** Shows [markers] (boxes in a [frameWidth]x[frameHeight] image) for [durationMs]. */
    fun setMarkers(markers: List<Marker>, frameWidth: Int, frameHeight: Int, durationMs: Long) {
        this.markers = markers
        markerFrameW = frameWidth
        markerFrameH = frameHeight
        markersUntilMs = SystemClock.elapsedRealtime() + durationMs
        invalidate()
        postInvalidateDelayed(durationMs + 50)
    }

    /** A short message under the status line, gone after [durationMs]. */
    fun flash(text: String, durationMs: Long) {
        flashText = text
        flashUntilMs = SystemClock.elapsedRealtime() + durationMs
        invalidate()
        postInvalidateDelayed(durationMs + 50)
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
        val now = SystemClock.elapsedRealtime()
        var panelTop = h * 0.12f
        flashText?.takeIf { now < flashUntilMs }?.let {
            statusPaint.textSize = h * 0.045f
            canvas.drawText(it, w / 2f, h * 0.15f, statusPaint)
            panelTop = h * 0.18f
        }
        drawPanel(canvas, w, h, panelTop)
        if (now < markersUntilMs) drawMarkers(canvas, w, h)
        val subtitleTop = drawSubtitles(canvas, w, h)

        val name = cardName ?: return
        namePaint.textSize = h * 0.075f
        detailPaint.textSize = h * 0.05f
        // Above the subtitles while they show
        val nameY = if (subtitleTop != null) minOf(h * 0.82f, subtitleTop - detailPaint.textSize * 2.2f) else h * 0.82f
        canvas.drawText(name, w / 2f, nameY, namePaint)
        cardDetails?.let { canvas.drawText(it, w / 2f, nameY + detailPaint.textSize * 1.4f, detailPaint) }
    }

    private fun drawPanel(canvas: Canvas, w: Float, h: Float, top: Float) {
        val header = panelHeader
        if (header == null && panelLines.isEmpty()) return
        val left = w * 0.06f
        val maxWidth = w * 0.88f
        var y = top
        header?.let {
            dimPaint.textSize = h * 0.035f
            y += dimPaint.textSize
            canvas.drawText(it, left, y, dimPaint)
            y += dimPaint.textSize * 0.4f
        }
        panelPaint.textSize = h * 0.045f
        val wrapped = panelLines.flatMap { TextWrap.wrap(it, panelPaint, maxWidth) }
        panelMaxScroll = (wrapped.size - PANEL_LINES).coerceAtLeast(0)
        val first = panelScroll.coerceIn(0, panelMaxScroll)
        for (line in wrapped.drop(first).take(PANEL_LINES)) {
            y += panelPaint.textSize * 1.25f
            canvas.drawText(line, left, y, panelPaint)
        }
        if (first + PANEL_LINES < wrapped.size) {
            y += panelPaint.textSize * 1.1f
            canvas.drawText("▼", left, y, dimPaint)
        }
    }

    /** Draws the subtitles from the bottom up; returns the top of the text, or null if there is none. */
    private fun drawSubtitles(canvas: Canvas, w: Float, h: Float): Float? {
        if (subtitles.isEmpty()) return null
        subtitlePaint.textSize = h * 0.045f
        val lines = subtitles.flatMap { TextWrap.wrap(it, subtitlePaint, w * 0.9f) }.takeLast(SUBTITLE_LINES)
        val step = subtitlePaint.textSize * 1.25f
        var y = h * 0.97f - step * (lines.size - 1)
        val top = y - subtitlePaint.textSize
        for (line in lines) {
            canvas.drawText(line, w / 2f, y, subtitlePaint)
            y += step
        }
        return top
    }

    private fun drawMarkers(canvas: Canvas, w: Float, h: Float) {
        if (markerFrameW <= 0 || markerFrameH <= 0) return
        // The snapshot shows the same view as the live frames, so the same mapping applies
        val scale = max(w / markerFrameW, h / markerFrameH) * zoom
        val left = (w - markerFrameW * scale) / 2f + offsetX * w
        val top = (h - markerFrameH * scale) / 2f + offsetY * h
        markerLabelPaint.textSize = h * 0.035f
        for (m in markers) {
            val l = m.box.left * scale + left
            val t = m.box.top * scale + top
            val r = m.box.right * scale + left
            val b = m.box.bottom * scale + top
            canvas.drawRect(l, t, r, b, markerPaint)
            canvas.drawText(m.label, (l + r) / 2f, b + markerLabelPaint.textSize * 1.1f, markerLabelPaint)
        }
    }

    private companion object {
        const val STALE_MS = 500L
        const val PANEL_LINES = 5
        const val SUBTITLE_LINES = 3
    }
}
