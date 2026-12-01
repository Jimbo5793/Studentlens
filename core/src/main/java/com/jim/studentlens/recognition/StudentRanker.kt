package com.jim.studentlens.recognition

import com.jim.studentlens.students.Student

/** A student and how similar the live face is to them. */
data class Candidate(val student: Student, val score: Float)

/**
 * Compares a live template with every enrolled student.
 *
 * A student's score is the similarity to their BEST-matching template: a
 * student enrolled with several templates (photo + mirror, or several poses)
 * only needs one of them to match well.
 *
 * Only templates made by the same model as the live template ([modelId]) are
 * compared – numbers from different models mean different things.
 */
object StudentRanker {

    /** All students with at least one template of [modelId], highest score first. */
    fun rank(template: FloatArray, students: List<Student>, modelId: String): List<Candidate> =
        students
            .mapNotNull { student ->
                val best = student.templates
                    .filter { it.model == modelId }
                    .maxOfOrNull { cosineSimilarity(template, it.embedding) }
                    ?: return@mapNotNull null
                Candidate(student, best)
            }
            .sortedByDescending { it.score }
}
