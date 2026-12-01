package com.jim.studentlens.students

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudentDetailsTest {

    @Test
    fun groupsMayHaveLettersHyphensAndBrackets() {
        listOf("9725003", "9723005-1", "9723005(a)", "IT-21", "100").forEach {
            assertTrue(it, StudentDetails.isValidGroup(it))
        }
    }

    @Test
    fun otherCharactersAndEmptyGroupsAreRejected() {
        listOf("", "9723 005", "97/23", "9723005_1", "a".repeat(33), "9723005.1").forEach {
            assertFalse(it, StudentDetails.isValidGroup(it))
        }
    }

    @Test
    fun yearsGoFromOneToFive() {
        assertEquals(1..5, StudentDetails.YEARS)
    }

    @Test
    fun cardShowsYearOrStaff() {
        assertEquals("9725003  ·  Year 2", StudentDetails("Anna", "9725003", 2).groupAndRole)
        assertEquals("9725003  ·  Staff", StudentDetails("Denis", "9725003", null, isStaff = true).groupAndRole)
    }
}

class ReEnrolmentTest {

    private fun student(vararg templates: Pair<String, String>) = Student(
        "1", StudentDetails("Anna", "1", 1), EnrolmentSource.GALLERY_PHOTO,
        templates.map { (pose, model) -> FaceTemplate(FloatArray(128), pose, model) },
    )

    @Test
    fun onlyOldModelTemplatesMeanReEnrolment() {
        assertTrue(student("PHOTO" to "old", "PHOTO_MIRRORED" to "old").needsReEnrolment("new"))
        assertFalse(student("PHOTO" to "old", "PHOTO" to "new").needsReEnrolment("new"))
    }

    @Test
    fun learnedViewsAloneAreNotAnEnrolment() {
        assertTrue(student("PHOTO" to "old", Student.LEARNED_POSE to "new").needsReEnrolment("new"))
    }
}
