package com.jim.studentlens.recognition

import com.jim.studentlens.students.Student

/**
 * Who the app compares faces with.
 *  - [Corridor]: everyone on the phone, with the normal (strict) threshold.
 *  - [Class]: only the groups in the lecture. Fewer people to be mistaken for,
 *    so a slightly lower threshold is used (RecognitionConfig.classMatchThreshold),
 *    and attendance can be taken.
 */
sealed interface RecognitionMode {

    /** The enrolled people this mode compares faces with. */
    fun candidates(students: List<Student>): List<Student>

    data object Corridor : RecognitionMode {
        override fun candidates(students: List<Student>) = students
    }

    data class Class(val groups: Set<String>) : RecognitionMode {
        override fun candidates(students: List<Student>) = students.filter { it.details.group in groups }
    }
}
