package com.jim.studentlens.snapshot

import com.jim.studentlens.recognition.Candidate
import com.jim.studentlens.students.Student

/**
 * Who is who in one room photo, with every student given to at most one face
 * and every face to at most one student.
 *
 * In a single photo, faces are compared with everyone expected at the lecture
 * (also people already marked present, so a face of someone present is never
 * handed to an absent look-alike). Pairs are taken best-first: the highest
 * score of all goes first, then the best among the faces and people left.
 *
 * A photo is one look, not several frames in a row, so a pair only counts as
 * [Assignment.confident] (marked present) when:
 *  - score >= strictScore,
 *  - the face is at least minMargin more like this student than anyone else, and
 *  - no other face in the photo comes within minMargin of this student.
 * Any other pair with score >= minScore is uncertain: it goes to the teacher's review list.
 */
object SnapshotAssignment {

    data class Assignment(
        val faceIndex: Int,
        val student: Student,
        val score: Float,
        /** Score minus this face's next-best person (1 if there is nobody else). */
        val margin: Float,
        val confident: Boolean,
        /** A person this face was nearly as similar to, if any. */
        val lookAlike: Student?,
    )

    /** [faces]: each face's ranking (best first, as StudentRanker gives it). */
    fun assign(faces: List<List<Candidate>>, minScore: Float, strictScore: Float, minMargin: Float): List<Assignment> {
        class Pair(val face: Int, val candidate: Candidate)

        val pairs = faces.flatMapIndexed { f, ranked -> ranked.filter { it.score >= minScore }.map { Pair(f, it) } }
            .sortedByDescending { it.candidate.score }
        val usedFaces = HashSet<Int>()
        val usedStudents = HashSet<String>()
        val result = mutableListOf<Assignment>()

        for (p in pairs) {
            val student = p.candidate.student
            if (p.face in usedFaces || student.id in usedStudents) continue
            usedFaces += p.face
            usedStudents += student.id

            val score = p.candidate.score
            val runnerUp = faces[p.face].firstOrNull { it.student.id != student.id }
            val margin = score - (runnerUp?.score ?: 0f)
            // Another face in the photo almost as much like this student?
            val rivalFace = faces.withIndex().any { (f, ranked) ->
                f != p.face && (ranked.firstOrNull { it.student.id == student.id }?.score ?: -1f) > score - minMargin
            }
            result += Assignment(
                faceIndex = p.face,
                student = student,
                score = score,
                margin = margin,
                confident = score >= strictScore && margin >= minMargin && !rivalFace,
                lookAlike = runnerUp?.takeIf { margin < minMargin }?.student,
            )
        }
        return result.sortedBy { it.faceIndex }
    }
}
