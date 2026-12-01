package com.jim.studentlens.recognition

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jim.studentlens.recognition.TestData.axis
import com.jim.studentlens.recognition.TestData.student
import com.jim.studentlens.recognition.TestData.vector
import com.jim.studentlens.students.FaceTemplate
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudentRankerTest {

    @Test
    fun bestTemplateCountsAndHighestScoreComesFirst() {
        val anna = student("anna", "Anna", axis(5), axis(0))
        val ben = student("ben", "Ben", axis(1))
        val ranked = StudentRanker.rank(vector(0.8f, 0.6f), listOf(ben, anna), TestData.MODEL)
        assertEquals(listOf("anna", "ben"), ranked.map { it.student.id })
        assertEquals(0.8f, ranked[0].score, 1e-5f)
    }

    @Test
    fun templatesOfAnotherModelAreNeverCompared() {
        // Anna's old-model template would match perfectly, but must be ignored
        val anna = student("anna", "Anna").copy(templates = listOf(
            FaceTemplate(axis(0), "PHOTO", "old-model"),
            FaceTemplate(axis(1), "PHOTO", TestData.MODEL),
        ))
        val ranked = StudentRanker.rank(axis(0), listOf(anna), TestData.MODEL)
        assertEquals(0f, ranked.single().score, 1e-5f)
    }

    @Test
    fun studentsWithOnlyOtherModelTemplatesAreLeftOut() {
        val old = student("old", "Old", axis(0), model = "old-model")
        val anna = student("anna", "Anna", axis(1))
        assertEquals(listOf("anna"), StudentRanker.rank(axis(0), listOf(old, anna), TestData.MODEL).map { it.student.id })
    }
}
