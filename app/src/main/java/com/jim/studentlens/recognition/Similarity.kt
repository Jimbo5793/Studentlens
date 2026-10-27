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
