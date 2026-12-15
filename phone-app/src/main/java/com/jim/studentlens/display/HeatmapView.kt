package com.jim.studentlens.display

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import com.jim.studentlens.debug.HeatGrid
import kotlin.math.max

/**
 * The heat map on the phone, over the camera image: the view split into the
 * HeatGrid's cells, each tinted by how often faces there were NOT recognised
 * (green = fine, red = mostly failed) with the main reason written in it.
 * In occlusion view the tint is how often faces there were covered or cut off.
 *
 * After a snapshot, the faces it had trouble with are marked (dashed box +
 * reason) for a few seconds.
 *
 * Cells are mapped onto the screen like the camera preview (FILL_CENTER), so
 * they sit over the part of the picture they count. Call setters on the main thread.
 */
class HeatmapView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    enum class Show { PROBLEMS, OCCLUSION }

    var show = Show.PROBLEMS
        set(value) {
            field = value
            invalidate()
        }

    /** As FaceOverlayView.fit: the camera image fitted inside the view instead of filling it. */
    var fit = false
        set(value) {
            field = value
            invalidate()
        }

    private var grid: HeatGrid? = null
    private var frameWidth = 4
    private var frameHeight = 3
    private var markers: List<GlassesOverlayView.Marker> = emptyList()
    private var markerFrameW = 0
    private var markerFrameH = 0
    private var markersUntilMs = 0L

    private val fill = Paint()
    private val line = Paint().apply {
        color = Color.argb(90, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    // The app's green, with a dark outline so it stays readable over the tinted cells
    private val text = Paint().apply {
        color = Color.rgb(0, 255, 102)
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        isAntiAlias = true
        setShadowLayer(5f, 0f, 0f, Color.BLACK)
    }
    private val legend = Paint().apply {
        color = Color.rgb(0, 255, 102)
        typeface = Typeface.MONOSPACE
        isAntiAlias = true
        setShadowLayer(3f, 0f, 0f, Color.BLACK)
    }
    private val markerPaint = Paint().apply {
        color = Color.rgb(0, 255, 102)
        style = Paint.Style.STROKE
        strokeWidth = 4f
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    /** [grid] is read while drawing; the caller keeps it up to date (and synchronised). */
    fun setGrid(grid: HeatGrid?, frameWidth: Int, frameHeight: Int) {
        this.grid = grid
        if (frameWidth > 0 && frameHeight > 0) {
            this.frameWidth = frameWidth
            this.frameHeight = frameHeight
        }
        invalidate()
    }

    fun setMarkers(markers: List<GlassesOverlayView.Marker>, frameWidth: Int, frameHeight: Int, durationMs: Long) {
        this.markers = markers
        markerFrameW = frameWidth
        markerFrameH = frameHeight
        markersUntilMs = SystemClock.elapsedRealtime() + durationMs
        invalidate()
        postInvalidateDelayed(durationMs + 50)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val g = grid ?: return
        val scale = if (fit) minOf(width.toFloat() / frameWidth, height.toFloat() / frameHeight)
        else max(width.toFloat() / frameWidth, height.toFloat() / frameHeight)
        val left = (width - frameWidth * scale) / 2f
        val top = (height - frameHeight * scale) / 2f
        val cellW = frameWidth * scale / g.columns
        val cellH = frameHeight * scale / g.rows
        text.textSize = (cellH * 0.18f).coerceIn(18f, 34f)

        synchronized(g) {
            for (r in 0 until g.rows) for (c in 0 until g.columns) {
                val cell = g.cell(c, r)
                val l = left + c * cellW
                val t = top + r * cellH
                if (cell.faces > 0) {
                    val rate = if (show == Show.PROBLEMS) cell.failureRate else cell.occluded.toFloat() / cell.faces
                    fill.color = Color.argb(110, (255 * rate).toInt(), (255 * (1 - rate)).toInt(), 0)
                    canvas.drawRect(l, t, l + cellW, t + cellH, fill)
                    val label = if (show == Show.PROBLEMS) cell.mainIssue?.short ?: "OK" else "${cell.occluded}"
                    canvas.drawText(label, l + cellW / 2, t + cellH / 2, text)
                    canvas.drawText("${(rate * 100).toInt()}% of ${cell.faces}", l + cellW / 2, t + cellH / 2 + text.textSize * 1.1f, text)
                }
                canvas.drawRect(l, t, l + cellW, t + cellH, line)
            }
            legend.textSize = 32f
            val what = if (show == Show.PROBLEMS) "not recognised, main reason" else "covered / cut off"
            canvas.drawText("HEAT MAP · $what · ${g.total} faces", 24f, height - 24f - legend.textSize * 4, legend)
        }

        if (SystemClock.elapsedRealtime() < markersUntilMs && markerFrameW > 0) {
            val ms = if (fit) minOf(width.toFloat() / markerFrameW, height.toFloat() / markerFrameH)
            else max(width.toFloat() / markerFrameW, height.toFloat() / markerFrameH)
            val ml = (width - markerFrameW * ms) / 2f
            val mt = (height - markerFrameH * ms) / 2f
            for (m in markers) {
                val b: Rect = m.box
                val l = b.left * ms + ml
                val r = b.right * ms + ml
                val bottom = b.bottom * ms + mt
                canvas.drawRect(l, b.top * ms + mt, r, bottom, markerPaint)
                canvas.drawText(m.label, (l + r) / 2, bottom + text.textSize * 1.2f, text)
            }
        }
    }
}
