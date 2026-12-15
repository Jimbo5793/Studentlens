package com.jim.studentlens.debug

import com.jim.studentlens.snapshot.Box
import com.jim.studentlens.snapshot.FaceIssue
import com.jim.studentlens.snapshot.FaceMeasure
import java.util.Locale

/**
 * One face as seen once – in a live frame or a snapshot. Numbers only: no
 * names, no student ids, no templates, no image.
 */
data class FaceLogEntry(
    val timeMs: Long,
    val source: Source,
    /** Snapshot number in its attendance list (null for live frames). */
    val snapshot: Int?,
    val frameWidth: Int,
    val frameHeight: Int,
    val box: Box,
    val measure: FaceMeasure,
    val rollDegrees: Float?,
    val bestScore: Float?,
    val margin: Float?,
    val issue: FaceIssue,
) {
    enum class Source { LIVE, SNAPSHOT }

    /** Where the face centre is, as a fraction of the frame (0..1). */
    val relX: Float get() = box.centerX / frameWidth
    val relY: Float get() = box.centerY / frameHeight
}

/**
 * Counts faces per area of the camera view: the view is split into a grid;
 * each face counts in the cell under its centre. Per cell: how many faces,
 * how many were not recognised and the main reason why.
 *
 * Live frames and snapshots both count – positions are fractions of the frame,
 * and both cameras' images have the same field of view.
 */
class HeatGrid(val columns: Int = 8, val rows: Int = 6) {

    class Cell {
        var faces = 0
            internal set
        val issues = IntArray(FaceIssue.entries.size)

        val failures: Int get() = faces - issues[FaceIssue.NONE.ordinal]
        val failureRate: Float get() = if (faces == 0) 0f else failures.toFloat() / faces

        /** The most frequent reason for failing here, or null if nothing failed. */
        val mainIssue: FaceIssue?
            get() = FaceIssue.entries.filter { it != FaceIssue.NONE && issues[it.ordinal] > 0 }
                .maxByOrNull { issues[it.ordinal] }

        /** Faces that were cut off or covered (the occlusion map). */
        val occluded: Int get() = issues[FaceIssue.COVERED.ordinal] + issues[FaceIssue.CUT_OFF.ordinal]
    }

    private val cells = Array(columns * rows) { Cell() }

    fun cell(column: Int, row: Int): Cell = cells[row * columns + column]

    fun add(relX: Float, relY: Float, issue: FaceIssue) {
        val c = (relX * columns).toInt().coerceIn(0, columns - 1)
        val r = (relY * rows).toInt().coerceIn(0, rows - 1)
        cells[r * columns + c].apply {
            faces++
            issues[issue.ordinal]++
        }
    }

    fun add(entry: FaceLogEntry) = add(entry.relX, entry.relY, entry.issue)

    fun clear() = cells.indices.forEach { cells[it] = Cell() }

    val total: Int get() = cells.sumOf { it.faces }
}

/** CSV files of the face log and of the grid (open in Excel or LibreOffice). */
object FaceLogCsv {

    fun entries(log: List<FaceLogEntry>): String = buildString {
        appendLine(
            "time_ms,source,snapshot,frame_w,frame_h,left,top,right,bottom,cell_x,cell_y,size_px,yaw,pitch,roll," +
                "brightness,contrast,sharpness,landmarks,clipped,best_score,margin,issue"
        )
        for (e in log) {
            val m = e.measure
            appendLine(
                listOf(
                    e.timeMs.toString(), e.source.name.lowercase(), e.snapshot?.toString() ?: "",
                    e.frameWidth.toString(), e.frameHeight.toString(),
                    e.box.left.toString(), e.box.top.toString(), e.box.right.toString(), e.box.bottom.toString(),
                    f(e.relX), f(e.relY), m.sizePx.toString(),
                    f(m.yawDegrees), f(m.pitchDegrees), f(e.rollDegrees),
                    f(m.brightness), f(m.contrast), f(m.sharpness),
                    if (m.hasLandmarks) "1" else "0", if (m.clipped) "1" else "0",
                    f(e.bestScore), f(e.margin), e.issue.name.lowercase(),
                ).joinToString(",")
            )
        }
    }

    fun grid(grid: HeatGrid): String = buildString {
        appendLine("cell_x,cell_y,faces,not_recognised,failure_rate,main_issue,occluded," +
            FaceIssue.entries.joinToString(",") { it.name.lowercase() })
        for (r in 0 until grid.rows) for (c in 0 until grid.columns) {
            val cell = grid.cell(c, r)
            appendLine(
                (listOf(c.toString(), r.toString(), cell.faces.toString(), cell.failures.toString(), f(cell.failureRate),
                    cell.mainIssue?.name?.lowercase() ?: "", cell.occluded.toString()) +
                    cell.issues.map { it.toString() }).joinToString(",")
            )
        }
    }

    private fun f(v: Float?) = v?.let { String.format(Locale.US, "%.3f", it) } ?: ""
}
