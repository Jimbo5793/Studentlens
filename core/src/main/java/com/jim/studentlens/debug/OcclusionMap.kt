package com.jim.studentlens.debug

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import com.jim.studentlens.recognition.cosineSimilarity

/**
 * Which parts of a face recognition depends on ("occlusion sensitivity").
 *
 * The prepared 112x112 face is copied with one square patch covered in grey;
 * the covered copy's template is compared with the uncovered one. A big drop
 * in similarity means that part of the face matters – covering it (a hand,
 * a mask, hair, glare on glasses) would hurt recognition. Repeated for every
 * patch of a [size]x[size] grid.
 *
 * Numbers only: the face image exists only while this runs and is never kept.
 */
class OcclusionMap(
    val size: Int,
    /** Similarity drop per patch, row by row (0 = no effect, larger = matters more). */
    val drops: FloatArray,
) {
    fun drop(column: Int, row: Int) = drops[row * size + column]
    val maxDrop: Float get() = drops.maxOrNull() ?: 0f

    companion object {
        /** [embed] turns a prepared face into a template (FaceMatcher.templateOfPrepared). */
        fun compute(face: Bitmap, size: Int = 7, embed: (Bitmap) -> FloatArray): OcclusionMap {
            val base = embed(face)
            val patchW = face.width.toFloat() / size
            val patchH = face.height.toFloat() / size
            val grey = Paint().apply { color = Color.rgb(128, 128, 128) }
            val covered = Bitmap.createBitmap(face.width, face.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(covered)
            val drops = FloatArray(size * size)
            for (r in 0 until size) for (c in 0 until size) {
                canvas.drawBitmap(face, 0f, 0f, null)
                canvas.drawRect(c * patchW, r * patchH, (c + 1) * patchW, (r + 1) * patchH, grey)
                drops[r * size + c] = (1f - cosineSimilarity(base, embed(covered))).coerceAtLeast(0f)
            }
            covered.recycle()
            return OcclusionMap(size, drops)
        }
    }
}
