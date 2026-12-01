package com.jim.studentlens.accuracy

import java.util.Locale

/** Average, lowest and highest of a set of similarity scores, as written to the diagnostics file. */
class ScoreStats(scores: Collection<Float>) {
    val count = scores.size
    val mean: Float = if (scores.isEmpty()) Float.NaN else scores.sum() / scores.size
    val min: Float = scores.minOrNull() ?: Float.NaN
    val max: Float = scores.maxOrNull() ?: Float.NaN

    /** e.g. "n=12 avg 0.712 min 0.530 max 0.901", or "n=0" when there were no scores. */
    override fun toString(): String =
        if (count == 0) "n=0" else String.format(Locale.US, "n=%d avg %.3f min %.3f max %.3f", count, mean, min, max)
}
