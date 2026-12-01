package com.jim.studentlens.accuracy

import com.jim.studentlens.recognition.cosineSimilarity
import com.jim.studentlens.students.Student
import java.util.Locale

/**
 * Accuracy measurement A: how similar the enrolled templates on the phone are –
 * no camera needed.
 *  - same person: every pair of one student's own templates (photo, mirror,
 *    poses, learned views). High is good: the views agree.
 *  - different people: for every pair of students, their most similar pair of
 *    templates. Low is good: the closer this gets to the name threshold
 *    (0.6 / 0.55), the more likely those two are confused.
 * Only templates of [modelId] are used.
 */
object TemplateReport {

    class Result(
        val samePerson: ScoreStats,
        val differentPeople: ScoreStats,
        /** Each student's most similar other student, most similar pairs first. */
        val nearest: List<Triple<String, String, Float>>,
        val studentsUsed: Int,
    ) {
        fun lines(): List<String> = buildList {
            add("enrolled templates: $studentsUsed students")
            add("  same person (own templates): $samePerson")
            add("  different people (best pair): $differentPeople")
            nearest.forEach { (a, b, s) -> add(String.format(Locale.US, "  nearest: %s ~ %s %.3f", a, b, s)) }
        }
    }

    fun measure(students: List<Student>, modelId: String): Result {
        val templates = students
            .map { it to it.templates.filter { t -> t.model == modelId }.map { t -> t.embedding } }
            .filter { it.second.isNotEmpty() }

        val same = mutableListOf<Float>()
        for ((_, own) in templates) {
            for (i in own.indices) for (j in i + 1 until own.size) same += cosineSimilarity(own[i], own[j])
        }

        val different = mutableListOf<Float>()
        val nearestOther = mutableMapOf<String, Pair<String, Float>>()
        for (i in templates.indices) for (j in i + 1 until templates.size) {
            val (a, aT) = templates[i]
            val (b, bT) = templates[j]
            val best = aT.maxOf { x -> bT.maxOf { y -> cosineSimilarity(x, y) } }
            different += best
            for ((me, other) in listOf(a to b, b to a)) {
                if (best > (nearestOther[me.id]?.second ?: Float.NEGATIVE_INFINITY)) nearestOther[me.id] = other.details.name to best
            }
        }

        val nearest = templates.mapNotNull { (s, _) ->
            nearestOther[s.id]?.let { (other, score) -> Triple(s.details.name, other, score) }
        }.sortedByDescending { it.third }
        return Result(ScoreStats(same), ScoreStats(different), nearest, templates.size)
    }
}
