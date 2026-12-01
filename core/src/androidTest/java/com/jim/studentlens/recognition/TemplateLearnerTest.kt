package com.jim.studentlens.recognition

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.recognition.TestData.axis
import com.jim.studentlens.recognition.TestData.face
import com.jim.studentlens.recognition.TestData.student
import com.jim.studentlens.recognition.TestData.vector
import com.jim.studentlens.students.FaceTemplate
import com.jim.studentlens.students.Student
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TemplateLearnerTest {

    private val config = RecognitionConfig()
    private val anna = student("anna", "Anna", axis(0))
    /** 0.8 similar to Anna's enrolment: confident, but a new view (< 0.9). */
    private val live = vector(0.8f, 0.6f)
    private val bigFace = face(20, 20, 220, 220)

    /** A checkerboard: very sharp, so the sharpness check passes. */
    private val sharpFrame = CameraFrame(
        Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888).apply {
            for (x in 0 until width) for (y in 0 until height) {
                setPixel(x, y, if ((x / 4 + y / 4) % 2 == 0) Color.WHITE else Color.BLACK)
            }
        },
        0,
    )
    private val flatFrame = CameraFrame(Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888), 0)

    private fun decision(s: Student, score: Float = 0.8f, margin: Float = 0.5f) =
        IdentityDecider.Decision(s, Candidate(s, score), score - margin, margin, "showing")

    private fun consider(
        learner: TemplateLearner = TemplateLearner(config, TestData.MODEL),
        s: Student = anna,
        d: IdentityDecider.Decision = decision(s),
        template: FloatArray = live,
        frame: CameraFrame = sharpFrame,
        f: FaceResult = bigFace,
        now: Long = 10_000,
    ) = learner.consider(s, d, template, frame, f, now)

    @Test
    fun learnsAConfidentNewView() {
        val updated = consider()
        assertNotNull(updated)
        assertEquals(2, updated!!.templates.size)
        assertEquals(TemplateLearner.LEARNED, updated.templates.last().pose)
    }

    @Test
    fun skipsLowScoreOrSmallMargin() {
        assertNull(consider(d = decision(anna, score = 0.7f)))
        assertNull(consider(d = decision(anna, margin = 0.2f)))
    }

    @Test
    fun skipsWhenNotConfirmedThisFrame() {
        val followedOnly = IdentityDecider.Decision(null, Candidate(anna, 0.8f), 0.3f, 0.5f, "agreeing 3/5")
        assertNull(consider(d = followedOnly))
    }

    @Test
    fun skipsAViewItAlreadyHas() {
        assertNull(consider(template = vector(0.95f, 0.3f))) // 0.95 similar to the enrolment
    }

    @Test
    fun skipsFacesThatNoLongerMatchTheEnrolment() {
        // Matches a learned template, but only 0.4 similar to the enrolled photo
        val drifted = vector(0.4f, 0f, 0.9f)
        val withLearned = anna.copy(templates = anna.templates + FaceTemplate(vector(0.3f, 0f, 1f), TemplateLearner.LEARNED, TestData.MODEL))
        assertNull(consider(s = withLearned, d = decision(withLearned), template = drifted))
    }

    @Test
    fun skipsFacesLessLikeTheEnrolmentThanARecognisedFace() {
        // 0.55 like the enrolled photo: enough before (0.5), but below the 0.6 needed to show a name
        assertNull(consider(template = vector(0.55f, 0.835f)))
        // 0.65: learned
        assertNotNull(consider(template = vector(0.65f, 0.76f)))
    }

    @Test
    fun learnedTemplatesGetTheRunningModelsId() {
        assertEquals(TestData.MODEL, consider()!!.templates.last().model)
    }

    @Test
    fun skipsSmallOrBlurryFaces() {
        assertNull(consider(f = face(20, 20, 100, 100)))
        assertNull(consider(frame = flatFrame))
    }

    @Test
    fun learnsAtMostOncePerInterval() {
        val learner = TemplateLearner(config, TestData.MODEL)
        val first = consider(learner, now = 10_000)!!
        assertNull(consider(learner, s = first, d = decision(first), template = vector(0.8f, 0f, 0.6f), now = 11_000))
        assertNotNull(consider(learner, s = first, d = decision(first), template = vector(0.8f, 0f, 0.6f), now = 13_100))
    }

    @Test
    fun replacesTheOldestWhenFull() {
        val learned = (1..config.learnMaxTemplates).map { FaceTemplate(axis(it), TemplateLearner.LEARNED, TestData.MODEL) }
        val full = anna.copy(templates = anna.templates + learned)
        val updated = consider(s = full, d = decision(full))!!
        val kept = updated.templates.filter { it.pose == TemplateLearner.LEARNED }
        assertEquals(config.learnMaxTemplates, kept.size)
        assertEquals(1f, kept.first().embedding[2], 0f) // axis(1) was dropped, axis(2) is now first
        assertEquals("PHOTO", updated.templates.first().pose) // the enrolment is never replaced
    }
}
