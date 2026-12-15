package com.jim.studentlens.snapshot

import android.graphics.Bitmap
import android.graphics.Rect
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.recognition.FaceMatcher
import com.jim.studentlens.recognition.FaceQuality
import com.jim.studentlens.recognition.FaceResult
import com.jim.studentlens.recognition.StudentRanker
import com.jim.studentlens.students.Student

/** One face found in a snapshot, with what became of it. */
class SnapshotFace(
    val face: FaceResult,
    val measure: FaceMeasure,
    val issue: FaceIssue,
    /** The student given to this face, if any (confident or for review). */
    val assignment: SnapshotAssignment.Assignment?,
    val bestScore: Float?,
    val margin: Float?,
)

class SnapshotResult(
    val width: Int,
    val height: Int,
    val faces: List<SnapshotFace>,
    val tookMs: Long,
) {
    val confident: List<SnapshotAssignment.Assignment> get() = faces.mapNotNull { f -> f.assignment?.takeIf { it.confident } }
    val uncertain: List<SnapshotAssignment.Assignment> get() = faces.mapNotNull { f -> f.assignment?.takeIf { !it.confident } }
}

/**
 * Snapshot attendance: finds and recognises every face in one high-resolution
 * room photo.
 *
 *  1. Faces are searched in the whole photo (big, near faces) and in
 *     overlapping tiles (small faces at the back – see Tiling); duplicates are merged.
 *  2. Every face is measured (size, light, sharpness, angle – numbers only)
 *     and, unless it is hopelessly small, turned into a template.
 *  3. Templates are compared with the lecture's people, and every student is
 *     given to at most one face (SnapshotAssignment).
 *  4. Each face gets a reason if it wasn't confidently recognised (FaceIssues).
 *
 * Blocking (about a second or two); call on a background thread with the
 * matcher not used elsewhere meanwhile (RecognitionPipeline.analyzeSnapshot).
 */
class SnapshotAnalyzer(private val matcher: FaceMatcher, private val config: RecognitionConfig) {

    fun analyze(frame: CameraFrame, candidates: List<Student>, startMs: Long, nowMs: () -> Long): SnapshotResult {
        val found = findFaces(frame)
        val limits = config.issueLimits(config.snapshotStrictScore)
        val measures = found.map { FaceQuality.measure(frame, it) }

        // Faces far below the size the model works at give meaningless templates
        val rankings = found.mapIndexed { i, face ->
            if (measures[i].sizePx < HOPELESS_PX || measures[i].clipped) emptyList()
            else StudentRanker.rank(matcher.createTemplate(frame, face), candidates, matcher.modelId)
        }
        val assignments = SnapshotAssignment.assign(
            rankings, config.reviewMinScore, config.snapshotStrictScore, config.minMargin,
        ).associateBy { it.faceIndex }

        val faces = found.mapIndexed { i, face ->
            val a = assignments[i]
            val best = rankings[i].firstOrNull()
            val margin = a?.margin ?: best?.let { it.score - (rankings[i].getOrNull(1)?.score ?: 0f) }
            SnapshotFace(
                face = face,
                measure = measures[i],
                issue = FaceIssues.classify(measures[i], a?.score ?: best?.score, margin, a?.confident == true, limits),
                assignment = a,
                bestScore = a?.score ?: best?.score,
                margin = margin,
            )
        }
        return SnapshotResult(frame.width, frame.height, faces, nowMs() - startMs)
    }

    /** Whole photo + tiles, duplicates merged. Boxes and landmarks in photo pixels. */
    private fun findFaces(frame: CameraFrame): List<FaceResult> {
        val all = mutableListOf<FaceResult>()
        val meta = mutableListOf<Tiling.Found>()

        fun add(face: FaceResult, tile: Box?) {
            val b = face.box
            val box = Box(b.left, b.top, b.right, b.bottom)
            // At a tile edge that isn't also the photo's edge, the face may continue in the next tile
            val atEdge = tile != null && (
                (b.left <= tile.left + EDGE_PX && tile.left > 0) ||
                    (b.top <= tile.top + EDGE_PX && tile.top > 0) ||
                    (b.right >= tile.right - EDGE_PX && tile.right < frame.width) ||
                    (b.bottom >= tile.bottom - EDGE_PX && tile.bottom < frame.height)
                )
            all += face
            meta += Tiling.Found(box, atEdge, face.landmarks != null)
        }

        matcher.detectFaces(frame, photo = true).forEach { add(it, null) }

        val tiles = Tiling.tiles(frame.width, frame.height, config.snapshotTileSize, config.snapshotTileOverlap)
        if (tiles.size > 1) {
            for (tile in tiles) {
                val crop = Bitmap.createBitmap(frame.bitmap, tile.left, tile.top, tile.width, tile.height)
                for (f in matcher.detectSmallFaces(CameraFrame(crop, frame.timestampNanos))) {
                    val dx = tile.left
                    val dy = tile.top
                    add(
                        f.copy(
                            box = Rect(f.box.left + dx, f.box.top + dy, f.box.right + dx, f.box.bottom + dy),
                            trackingId = null,
                            landmarks = f.landmarks?.translated(dx.toFloat(), dy.toFloat()),
                        ),
                        tile,
                    )
                }
                crop.recycle()
            }
        }
        return Tiling.keepDistinct(meta).map { all[it] }
    }

    private companion object {
        /** A box within this many pixels of a tile edge counts as touching it. */
        const val EDGE_PX = 4
        /** Faces narrower than this aren't even compared (their template would be noise). */
        const val HOPELESS_PX = 24
    }
}
