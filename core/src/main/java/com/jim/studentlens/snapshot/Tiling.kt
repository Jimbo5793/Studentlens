package com.jim.studentlens.snapshot

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** A rectangle in whole pixels (plain data, so the snapshot rules are testable without Android). */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val area: Long get() = width.toLong() * height
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom

    /** Intersection over union: 1 = the same box, 0 = not touching. */
    fun overlap(o: Box): Float {
        val w = min(right, o.right) - max(left, o.left)
        val h = min(bottom, o.bottom) - max(top, o.top)
        if (w <= 0 || h <= 0) return 0f
        val inter = w.toLong() * h
        return inter.toFloat() / (area + o.area - inter)
    }
}

/**
 * A high-resolution room photo is searched for faces in overlapping tiles.
 *
 * Why: the face detector looks for faces of at least a set fraction of the
 * image it is given. On a whole 3264-pixel-wide photo, students at the back
 * are far below that fraction and are missed; in a ~1100-pixel tile the same
 * faces are three times "bigger". Tiles overlap, so a face on the border
 * between two tiles is whole in at least one of them; the same face found in
 * two tiles is then merged ([keepDistinct]).
 */
object Tiling {

    /** Tiles at most [maxTile] pixels on each side, overlapping by [overlap] of their size, covering the image. */
    fun tiles(width: Int, height: Int, maxTile: Int, overlap: Float): List<Box> {
        fun starts(length: Int): List<Int> {
            if (length <= maxTile) return listOf(0)
            // n tiles of size maxTile with at least the wanted overlap
            val step = maxTile * (1 - overlap)
            val n = ceil((length - maxTile) / step).toInt() + 1
            val actualStep = (length - maxTile).toFloat() / (n - 1)
            return (0 until n).map { (it * actualStep).toInt() }
        }
        val tileW = min(width, maxTile)
        val tileH = min(height, maxTile)
        return starts(height).flatMap { y -> starts(width).map { x -> Box(x, y, x + tileW, y + tileH) } }
    }

    /** A face found by one detection pass: its box and how trustworthy that box is. */
    data class Found(
        val box: Box,
        /** The box touches the edge of its tile (not of the photo): the face may be cut off there. */
        val atTileEdge: Boolean,
        val hasLandmarks: Boolean,
    )

    /**
     * The same face found in several tiles (or in the whole-photo pass) is kept
     * once: boxes overlapping by at least [minOverlap], or one centred inside the
     * other, are duplicates. Of those, the best is kept: not at a tile edge, then
     * with landmarks, then the bigger box. Returns the indices of the kept faces.
     */
    fun keepDistinct(found: List<Found>, minOverlap: Float = 0.3f): List<Int> {
        val order = found.indices.sortedWith(
            compareBy<Int>({ found[it].atTileEdge }, { !found[it].hasLandmarks }, { -found[it].box.area })
        )
        val kept = mutableListOf<Int>()
        for (i in order) {
            val b = found[i].box
            val duplicate = kept.any { k ->
                val o = found[k].box
                b.overlap(o) >= minOverlap || o.contains(b.centerX, b.centerY) || b.contains(o.centerX, o.centerY)
            }
            if (!duplicate) kept += i
        }
        return kept.sorted()
    }
}
