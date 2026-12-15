package com.jim.studentlens.features

import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.jim.studentlens.Diagnostics
import com.jim.studentlens.debug.FaceLogCsv
import com.jim.studentlens.debug.FaceLogEntry
import com.jim.studentlens.debug.HeatGrid
import com.jim.studentlens.debug.OcclusionMap
import com.jim.studentlens.display.GlassesHud
import com.jim.studentlens.display.GlassesOverlayView
import com.jim.studentlens.display.HeatmapView
import com.jim.studentlens.recognition.RecognitionPipeline
import com.jim.studentlens.snapshot.Box
import com.jim.studentlens.snapshot.FaceIssue
import com.jim.studentlens.snapshot.SnapshotResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Heat map (debugging): shows WHERE in the view faces were not recognised and
 * WHY – so the teacher can fix the cause (light, distance, angle) instead of
 * walking around asking students to look at them.
 *
 *  - Every face checked live and every face in a snapshot is logged as numbers
 *    only (position, size, light, sharpness, angle, score, reason – no names,
 *    no ids, no images) and counted in a grid.
 *  - Phone: the grid over the camera image, tinted by failure rate with the
 *    main reason per cell; or the occlusion view (covered / cut-off faces).
 *  - After each snapshot: the faces it had trouble with are marked with their
 *    reason in the glasses and on the phone.
 *  - "Face areas": which parts of the face at the crosshair recognition depends
 *    on (OcclusionMap).
 *  - CSV export of the log and of the grid.
 *
 * The log lives in memory only and is gone when the app closes (or on Clear).
 */
class HeatmapFeature(
    private val activity: ComponentActivity,
    private val pipeline: RecognitionPipeline,
    private val hud: GlassesHud,
    private val view: HeatmapView,
    private val diagnostics: Diagnostics,
    private val onChanged: () -> Unit,
    /** Takes a room photo (attendance's snapshot), whose faces then show up here. */
    private val takeSnapshot: () -> Unit,
) : Feature {

    override val key = "heatmap"
    override val title = "Heat map"
    override val description = "where and why faces aren't recognised (debugging)"

    override var isOn = false
        private set

    private val grid = HeatGrid()
    private val log = ArrayList<FaceLogEntry>()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var redrawQueued = false
    private var frameW = 0
    private var frameH = 0

    private val exportFaces = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) write(uri) { synchronized(grid) { FaceLogCsv.entries(log.toList()) } }
    }
    private val exportGrid = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) write(uri) { synchronized(grid) { FaceLogCsv.grid(grid) } }
    }

    override fun turnOn() {
        isOn = true
        pipeline.onFaceLogged = ::add
        view.visibility = View.VISIBLE
        view.setGrid(grid, frameW, frameH)
    }

    override fun turnOff() {
        isOn = false
        pipeline.onFaceLogged = null
        view.visibility = View.GONE
    }

    override fun status(): String = "HEAT MAP ${grid.total}"

    override fun actions() = listOf(
        (if (view.show == HeatmapView.Show.PROBLEMS) "Show occlusion (covered / cut off)" else "Show problems") to {
            view.show = if (view.show == HeatmapView.Show.PROBLEMS) HeatmapView.Show.OCCLUSION else HeatmapView.Show.PROBLEMS
        },
        "Take a snapshot now (mark problem faces)" to takeSnapshot,
        "Summary" to ::showSummary,
        "Face areas that matter (face at the crosshair)" to ::faceAreas,
        "Export faces (CSV)" to { exportFaces.launch("faces_${stamp()}.csv") },
        "Export grid (CSV)" to { exportGrid.launch("heatmap_${stamp()}.csv") },
        "Clear" to {
            synchronized(grid) {
                grid.clear()
                log.clear()
            }
            view.invalidate()
            onChanged()
        },
    )

    /** Live faces, from the camera thread. */
    private fun add(entry: FaceLogEntry) {
        synchronized(grid) {
            if (log.size >= MAX_LOG) log.subList(0, MAX_LOG / 10).clear()
            log += entry
            grid.add(entry)
        }
        if (entry.source == FaceLogEntry.Source.LIVE) {
            frameW = entry.frameWidth
            frameH = entry.frameHeight
        }
        if (!redrawQueued) {
            redrawQueued = true
            main.postDelayed({
                redrawQueued = false
                view.setGrid(grid, frameW, frameH)
                onChanged()
            }, REDRAW_MS)
        }
    }

    /** After a snapshot (called on the main thread): log its faces and point out the troubled ones. */
    fun onSnapshot(result: SnapshotResult, number: Int?) {
        if (!isOn) return
        val now = System.currentTimeMillis()
        for (f in result.faces) {
            val b = f.face.box
            add(FaceLogEntry(now, FaceLogEntry.Source.SNAPSHOT, number, result.width, result.height,
                Box(b.left, b.top, b.right, b.bottom), f.measure, f.face.rollDegrees, f.bestScore, f.margin, f.issue))
        }
        val troubled = result.faces.filter { it.issue != FaceIssue.NONE }
        val markers = troubled.map { GlassesOverlayView.Marker(Rect(it.face.box), it.issue.short) }
        hud.showMarkers(markers, result.width, result.height, MARKER_MS)
        view.setMarkers(markers, result.width, result.height, MARKER_MS)
        val reasons = troubled.groupingBy { it.issue }.eachCount().entries.sortedByDescending { it.value }
        if (reasons.isNotEmpty()) {
            hud.flash(reasons.take(3).joinToString(" · ") { "${it.value} ${it.key.short}" }, MARKER_MS)
        }
    }

    private fun showSummary() {
        val text = synchronized(grid) {
            val counts = FaceIssue.entries.associateWith { issue -> log.count { it.issue == issue } }.filterValues { it > 0 }
            val snapshots = log.count { it.source == FaceLogEntry.Source.SNAPSHOT }
            buildString {
                appendLine("${log.size} faces logged ($snapshots in snapshots)")
                appendLine()
                counts.entries.sortedByDescending { it.value }.forEach { (issue, n) ->
                    appendLine("${issue.label}: $n (${n * 100 / log.size.coerceAtLeast(1)}%)")
                }
                appendLine()
                append(advice(counts))
            }
        }
        AlertDialog.Builder(activity).setTitle("Heat map").setMessage(text).setPositiveButton("Close", null).show()
    }

    /** What to change, from the most common image problem. */
    private fun advice(counts: Map<FaceIssue, Int>): String {
        val top = counts.filterKeys { it.isImageProblem }.maxByOrNull { it.value }?.key ?: return "No image problems so far."
        return "Most common image problem: ${top.label}. " + when (top) {
            FaceIssue.TOO_DARK -> "More light on the students, or avoid a window behind them."
            FaceIssue.TOO_BRIGHT -> "Avoid direct sun or a bright light on the faces."
            FaceIssue.FLAT_LIGHT -> "Light from one side or front gives faces more contrast."
            FaceIssue.BLURRY -> "Hold the head still for a moment when a snapshot is taken."
            FaceIssue.TOO_FAR -> "Take snapshots from closer, e.g. halfway into the room, or look at the back rows."
            FaceIssue.TURNED_AWAY -> "Faces turned away: look at the room from the front, where students face you."
            FaceIssue.COVERED -> "Faces partly covered (hands, masks, hair, other heads)."
            FaceIssue.CUT_OFF -> "Faces at the edge of the picture: centre the room in view."
            else -> ""
        }
    }

    private fun faceAreas() {
        Toast.makeText(activity, "Look at a face – measuring…", Toast.LENGTH_SHORT).show()
        pipeline.requestOcclusionMap { map ->
            activity.runOnUiThread {
                if (map == null) Toast.makeText(activity, "Not available for this matcher", Toast.LENGTH_LONG).show()
                else showOcclusion(map)
            }
        }
    }

    private fun showOcclusion(map: OcclusionMap) {
        val grid = object : View(activity) {
            val paint = Paint()
            val text = Paint().apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                textSize = 28f
                isAntiAlias = true
            }

            override fun onMeasure(w: Int, h: Int) {
                val side = MeasureSpec.getSize(w)
                setMeasuredDimension(side, side)
            }

            override fun onDraw(canvas: Canvas) {
                val cell = width.toFloat() / map.size
                val max = map.maxDrop.coerceAtLeast(0.01f)
                for (r in 0 until map.size) for (c in 0 until map.size) {
                    val v = map.drop(c, r) / max
                    paint.color = Color.rgb((255 * v).toInt(), (60 * (1 - v)).toInt(), (120 * (1 - v)).toInt())
                    canvas.drawRect(c * cell, r * cell, (c + 1) * cell - 2, (r + 1) * cell - 2, paint)
                    canvas.drawText("%.2f".format(Locale.US, map.drop(c, r)), c * cell + cell / 2, r * cell + cell / 2 + 10, text)
                }
            }
        }.apply { setPadding(32, 16, 32, 16) }
        AlertDialog.Builder(activity)
            .setTitle("Which parts of this face matter")
            .setMessage("Each square of the aligned face was covered in turn. The number is how much the match dropped " +
                "(red = covering this part hurts recognition most). Nothing is stored.")
            .setView(grid)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun write(uri: Uri, content: () -> String) {
        try {
            activity.contentResolver.openOutputStream(uri)!!.use { it.write(content().toByteArray()) }
            Toast.makeText(activity, "Exported", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            diagnostics.log("heat map export failed: $e")
            Toast.makeText(activity, "Could not save the file", Toast.LENGTH_LONG).show()
        }
    }

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())

    private companion object {
        const val MAX_LOG = 50_000
        const val REDRAW_MS = 500L
        const val MARKER_MS = 10_000L
    }
}
