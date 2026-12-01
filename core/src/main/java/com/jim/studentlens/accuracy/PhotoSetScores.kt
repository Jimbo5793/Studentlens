package com.jim.studentlens.accuracy

import com.jim.studentlens.recognition.cosineSimilarity
import java.util.Locale

/** The templates made from one photo: the photo itself, and (for enrolment photos) its mirror image. */
class PhotoTemplates(val main: FloatArray, val mirror: FloatArray?)

/**
 * Accuracy measurement B, the scoring part: given templates made from a set of
 * labelled photos (several per person), how well would recognition work?
 *
 *  - same person: every pair of photos of one person (high is good)
 *  - different people: every pair of photos of two people (low is good)
 *  - recognition: each person is "enrolled" from their first photo – as the app
 *    enrols from one ID photo – and each of their other photos is then looked up
 *    among everyone, with the app's rule for one frame: best score at least the
 *    threshold and at least [margin] ahead of the next person. Each lookup ends
 *    as named correctly, named wrongly, or not named. (The app also needs 5 frames
 *    in a row; that only makes it stricter.)
 *
 * Making the templates (camera-free, from photos) is done by the caller, so this
 * part is plain maths and can be tested without Android.
 */
object PhotoSetScores {

    class Outcome(val correct: Int, val wrong: Int, val notNamed: Int) {
        val total get() = correct + wrong + notNamed
        override fun toString() = String.format(
            Locale.US, "correct %.1f%%  wrong %.1f%%  not named %.1f%%",
            100.0 * correct / total, 100.0 * wrong / total, 100.0 * notNamed / total,
        )
    }

    class Result(
        val samePerson: ScoreStats,
        val differentPeople: ScoreStats,
        /** Each looked-up photo's score against its own person's enrolment. */
        val ownEnrolment: ScoreStats,
        /** Lookup outcome per threshold. */
        val named: Map<Float, Outcome>,
        val lookups: Int,
    ) {
        fun lines(): List<String> = buildList {
            add("  same person: $samePerson")
            add("  different people: $differentPeople")
            add("  vs own enrolment: $ownEnrolment")
            named.forEach { (t, o) -> add(String.format(Locale.US, "  recognised at %.2f: %s (of %d)", t, o, lookups)) }
        }
    }

    /**
     * [people]: each person's photo templates; the first photo is their enrolment.
     * [useMirror]: whether the enrolment also uses the mirror template, as SinglePhotoEnrolment does.
     */
    fun score(
        people: Map<String, List<PhotoTemplates>>,
        useMirror: Boolean,
        thresholds: List<Float>,
        margin: Float,
    ): Result {
        val names = people.keys.filter { people.getValue(it).isNotEmpty() }

        val same = mutableListOf<Float>()
        for (name in names) {
            val photos = people.getValue(name)
            for (i in photos.indices) for (j in i + 1 until photos.size) same += cosineSimilarity(photos[i].main, photos[j].main)
        }
        val different = mutableListOf<Float>()
        for (a in names.indices) for (b in a + 1 until names.size) {
            for (x in people.getValue(names[a])) for (y in people.getValue(names[b])) different += cosineSimilarity(x.main, y.main)
        }

        val enrolled = names.associateWith { name ->
            val first = people.getValue(name).first()
            listOfNotNull(first.main, if (useMirror) first.mirror else null)
        }
        val counts = thresholds.associateWith { IntArray(3) } // correct, wrong, not named
        val own = mutableListOf<Float>()
        var lookups = 0
        for (name in names) {
            for (probe in people.getValue(name).drop(1)) {
                lookups++
                val ranked = enrolled.map { (who, templates) -> who to templates.maxOf { cosineSimilarity(probe.main, it) } }
                    .sortedByDescending { it.second }
                own += ranked.first { it.first == name }.second
                val (best, bestScore) = ranked.first()
                val second = ranked.getOrNull(1)?.second ?: 0f
                for ((t, c) in counts) {
                    when {
                        bestScore < t || bestScore - second < margin -> c[2]++
                        best == name -> c[0]++
                        else -> c[1]++
                    }
                }
            }
        }
        return Result(
            ScoreStats(same), ScoreStats(different), ScoreStats(own),
            counts.mapValues { (_, c) -> Outcome(c[0], c[1], c[2]) }, lookups,
        )
    }
}
