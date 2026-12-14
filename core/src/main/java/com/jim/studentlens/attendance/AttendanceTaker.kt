package com.jim.studentlens.attendance

import com.jim.studentlens.students.Student

/**
 * What the recognition pipeline needs while attendance is being taken.
 * All calls come from the camera thread.
 *
 * Two outcomes for a face, never more:
 *  - it meets the strict attendance rule -> [markPresent]
 *  - it only looks like an expected student -> [noteUncertain]: the teacher
 *    decides later on the review list; nobody is marked automatically from it.
 */
interface AttendanceTaker {
    /** Expected at this lecture and not yet marked present. */
    fun isWaiting(studentId: String): Boolean

    /** Marked present (by face, by hand or after review). */
    fun isPresent(studentId: String): Boolean

    /** The face met the strict attendance rule. */
    fun markPresent(student: Student)

    /**
     * A face's best match was [student] with [score], but it has not (yet) met the
     * strict rule. [lookAlike] is a second person it was nearly as similar to, if any.
     */
    fun noteUncertain(student: Student, score: Float, lookAlike: Student?)
}
