package com.jim.studentlens.accuracy

import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.FaceTemplate
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class AccuracyMathTest {

    private fun vector(vararg w: Float): FloatArray {
        val v = FloatArray(128)
        w.forEachIndexed { i, x -> v[i] = x }
        val length = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        return FloatArray(128) { v[it] / length }
    }

    private fun axis(i: Int) = FloatArray(128).also { it[i] = 1f }

    @Test
    fun statsOfScores() {
        val s = ScoreStats(listOf(0.5f, 0.7f, 0.9f))
        assertEquals(0.7f, s.mean, 1e-6f)
        assertEquals("n=3 avg 0.700 min 0.500 max 0.900", s.toString())
        assertEquals("n=0", ScoreStats(emptyList()).toString())
    }

    @Test
    fun lookupsAreCorrectWrongOrNotNamed() {
        val people = mapOf(
            "anna" to listOf(PhotoTemplates(axis(0), null), PhotoTemplates(vector(0.9f, 0.1f), null)),   // clearly Anna
            "ben" to listOf(PhotoTemplates(axis(1), null), PhotoTemplates(vector(0.7f, 0.7f), null)),    // between Anna and Ben
            "cara" to listOf(PhotoTemplates(axis(2), null), PhotoTemplates(vector(0.9f, 0f, 0.3f), null)), // looks like Anna
        )
        val o = PhotoSetScores.score(people, useMirror = false, thresholds = listOf(0.6f), margin = 0.1f).named.getValue(0.6f)
        assertEquals(1, o.correct)  // anna
        assertEquals(1, o.wrong)    // cara named as Anna
        assertEquals(1, o.notNamed) // ben: Anna and Ben too close
    }

    @Test
    fun theMirrorTemplateIsUsedOnlyWhenAsked() {
        // Anna's second photo matches only the mirror image of her enrolment photo
        val people = mapOf(
            "anna" to listOf(PhotoTemplates(axis(0), axis(5)), PhotoTemplates(axis(5), null)),
            "ben" to listOf(PhotoTemplates(axis(1), axis(6)), PhotoTemplates(axis(1), null)),
        )
        val without = PhotoSetScores.score(people, useMirror = false, listOf(0.6f), 0.1f)
        val with = PhotoSetScores.score(people, useMirror = true, listOf(0.6f), 0.1f)
        assertEquals(1, without.named.getValue(0.6f).correct) // only Ben
        assertEquals(2, with.named.getValue(0.6f).correct)
        assertTrue(with.ownEnrolment.mean > without.ownEnrolment.mean)
    }

    @Test
    fun enrolledTemplateReport() {
        fun student(id: String, vararg t: FloatArray) =
            Student(id, StudentDetails(id, "1", 1), EnrolmentSource.GALLERY_PHOTO, t.map { FaceTemplate(it, "PHOTO", "m") })
        val anna = student("Anna", axis(0), vector(0.8f, 0f, 0.6f))
        val ben = student("Ben", vector(0.5f, 0.866f))
        val r = TemplateReport.measure(listOf(anna, ben), "m")
        assertEquals(1, r.samePerson.count)
        assertEquals(0.8f, r.samePerson.mean, 1e-5f)
        assertEquals(0.5f, r.differentPeople.max, 1e-3f)
        assertEquals("Anna", r.nearest.first().first)
        assertEquals(0, TemplateReport.measure(listOf(anna, ben), "other-model").studentsUsed)
    }
}
