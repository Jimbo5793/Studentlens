package com.jim.studentlens.recognition

/**
 * Cosine similarity of two templates: 1 = identical direction, 0 = unrelated.
 * Templates are L2-normalised (length 1), so it is simply the dot product.
 */
fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
    var dot = 0f
    for (i in a.indices) dot += a[i] * b[i]
    return dot
}

/**
 * A similarity transform: rotation + uniform scale + shift (no stretching, no mirroring).
 * It maps (x, y) to
 *   x' = a·x − b·y + tx
 *   y' = b·x + a·y + ty
 * where a = scale·cos(angle) and b = scale·sin(angle).
 */
data class SimilarityTransform(val a: Float, val b: Float, val tx: Float, val ty: Float) {

    fun apply(p: Point) = Point(a * p.x - b * p.y + tx, b * p.x + a * p.y + ty)

    companion object {
        /**
         * The transform that moves [from] onto [to] as closely as possible (least
         * squares: the smallest total of squared distances). Needs at least two points.
         *
         * How: shift both point sets so their averages are at 0, which leaves only
         * rotation and scale; for those, least squares has a direct answer:
         *   a = Σ(u·p + v·q) / Σ(u² + v²)
         *   b = Σ(u·q − v·p) / Σ(u² + v²)
         * with (u, v) the centred [from] points and (p, q) the centred [to] points.
         * The shift then moves the average of [from] onto the average of [to].
         */
        fun fit(from: List<Point>, to: List<Point>): SimilarityTransform {
            require(from.size == to.size && from.size >= 2) { "need at least two pairs of points" }
            val fx = from.map { it.x }.average().toFloat()
            val fy = from.map { it.y }.average().toFloat()
            val tx = to.map { it.x }.average().toFloat()
            val ty = to.map { it.y }.average().toFloat()

            var sumUP = 0f
            var sumUQ = 0f
            var sumNorm = 0f
            for (i in from.indices) {
                val u = from[i].x - fx
                val v = from[i].y - fy
                val p = to[i].x - tx
                val q = to[i].y - ty
                sumUP += u * p + v * q
                sumUQ += u * q - v * p
                sumNorm += u * u + v * v
            }
            require(sumNorm > 0f) { "the points must not all be in the same place" }
            val a = sumUP / sumNorm
            val b = sumUQ / sumNorm
            return SimilarityTransform(a, b, tx - (a * fx - b * fy), ty - (b * fx + a * fy))
        }
    }
}
