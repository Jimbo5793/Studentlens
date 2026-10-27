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
 */
object StudentRanker {

    /** All students with at least one template, highest score first. */
    fun rank(template: FloatArray, students: List<Student>): List<Candidate> =
        students
            .filter { it.templates.isNotEmpty() }
            .map { student ->
                val best = student.templates.maxOf { cosineSimilarity(template, it.embedding) }
                Candidate(student, best)
            }
            .sortedByDescending { it.score }
}
