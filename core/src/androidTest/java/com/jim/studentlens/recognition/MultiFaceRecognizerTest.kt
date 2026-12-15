package com.jim.studentlens.recognition

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.recognition.TestData.axis
import com.jim.studentlens.recognition.TestData.face
import com.jim.studentlens.recognition.TestData.student
import com.jim.studentlens.recognition.TestData.vector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Frames are 1000x1000 (crosshair at 500, 500). Each face's "template" is chosen
 * by the test through [templates], keyed by tracking id, so we control who each face looks like.
 */
@RunWith(AndroidJUnit4::class)
class MultiFaceRecognizerTest {

    private val config = RecognitionConfig() // 0.6 threshold, 0.1 margin, 5 frames, 2 faces per frame
    private val anna = student("anna", "Anna", axis(0))
    private val ben = student("ben", "Ben", axis(1))
    private val cara = student("cara", "Cara", axis(2))
    private val everyone = listOf(anna, ben, cara)

    private val templates = mutableMapOf<Int, FloatArray>()
    private var checkedIds = mutableListOf<Int>()
    private var now = 0L

    private fun MultiFaceRecognizer.frame(
        vararg faces: FaceResult,
        candidates: List<com.jim.studentlens.students.Student> = everyone,
        skip: (FaceResult) -> String? = { null },
        attendanceWanted: (com.jim.studentlens.students.Student) -> Boolean = { false },
    ): MultiFaceRecognizer.Result {
        now += 33
        return process(faces.toList(), 1000, 1000, now, candidates, skip, TestData.MODEL, attendanceWanted) { f ->
            checkedIds += f.trackingId!!
            templates.getValue(f.trackingId!!)
        }
    }

    private fun MultiFaceRecognizer.Result.nameOf(trackingId: Int) =
        faces.first { it.face.trackingId == trackingId }.student?.details?.name

    private val left = face(100, 400, 300, 600, 1)
    private val middle = face(400, 400, 600, 600, 2)   // under the crosshair
    private val right = face(700, 400, 900, 600, 3)

    @Test
    fun namesEveryFaceAfterFiveConfidentChecksEach() {
        templates[1] = axis(0); templates[2] = axis(1)
        val r = MultiFaceRecognizer(config)
        var result = r.frame(left, middle)
        repeat(3) { result = r.frame(left, middle) }
        assertNull(result.nameOf(1))
        result = r.frame(left, middle)
        assertEquals("Anna", result.nameOf(1))
        assertEquals("Ben", result.nameOf(2))
        assertEquals("Ben", result.primary!!.student!!.details.name)
    }

    @Test
    fun atMostTwoFacesAreCheckedPerFrameAndTheyTakeTurns() {
        templates[1] = axis(0); templates[2] = axis(1); templates[3] = axis(2)
        val r = MultiFaceRecognizer(config)
        r.frame(left, middle, right)
        assertEquals(listOf(2, 1), checkedIds) // the crosshair face first
        checkedIds.clear()
        r.frame(left, middle, right)
        assertEquals(2, checkedIds.size)
        assertTrue("the face that waited is checked now", 3 in checkedIds)

        // Everyone is named after enough frames
        var result = r.frame(left, middle, right)
        repeat(20) { result = r.frame(left, middle, right) }
        assertEquals(listOf("Anna", "Ben", "Cara"), listOf(1, 2, 3).map { result.nameOf(it) })
    }

    @Test
    fun namedFacesAreOnlyRecheckedOncePerSecond() {
        templates[1] = axis(0)
        val r = MultiFaceRecognizer(config)
        repeat(5) { r.frame(left) }
        checkedIds.clear()
        repeat(10) { r.frame(left) } // 330 ms
        assertTrue(checkedIds.isEmpty())
        repeat(25) { r.frame(left) } // past 1 s
        assertEquals(1, checkedIds.size)
    }

    @Test
    fun aNameStaysWhileTheFaceIsTurnedAway() {
        templates[1] = axis(0)
        val r = MultiFaceRecognizer(config)
        repeat(5) { r.frame(left) }
        val result = r.frame(left, skip = { "not frontal" })
        assertEquals("Anna", result.nameOf(1))
        assertTrue(result.faces.single().status.startsWith("following"))
    }

    @Test
    fun aNameGoesWhenTheFaceIsGoneLongerThanTheGraceTime() {
        templates[1] = axis(0)
        val r = MultiFaceRecognizer(config)
        repeat(5) { r.frame(left) }
        repeat(10) { r.frame() } // 330 ms without the face
        templates[9] = axis(0)
        assertEquals("Anna", r.frame(face(105, 400, 305, 600, 9)).nameOf(9)) // found again nearby: name kept
        repeat(20) { r.frame() } // 660 ms
        assertNull(r.frame(left).nameOf(1))
    }

    @Test
    fun onePersonIsOnlyNamedOnce() {
        // Two faces that both look like Anna; the right one more so
        templates[1] = vector(0.8f, 0.2f)
        templates[3] = axis(0)
        val r = MultiFaceRecognizer(config)
        var result = r.frame(left, right)
        repeat(10) { result = r.frame(left, right) }
        assertEquals("Anna", result.nameOf(3))
        assertNull(result.nameOf(1))
    }

    @Test
    fun lookAlikesWithoutAClearWinnerGetNoName() {
        templates[2] = vector(1f, 0.95f) // almost equally Anna and Ben
        val r = MultiFaceRecognizer(config)
        var result = r.frame(middle)
        repeat(10) { result = r.frame(middle) }
        assertNull(result.nameOf(2))
        assertEquals("margin too small", result.faces.single().status)
    }

    @Test
    fun classModeOnlyComparesWithTheLecturesPeople() {
        templates[2] = axis(2) // Cara, who is not in this lecture
        val r = MultiFaceRecognizer(config.forMode(RecognitionMode.Class(setOf("IT-21"))))
        var result = r.frame(middle, candidates = listOf(anna, ben))
        repeat(10) { result = r.frame(middle, candidates = listOf(anna, ben)) }
        assertNull(result.nameOf(2))
    }

    @Test
    fun classModeAcceptsSlightlyLowerScores() {
        templates[2] = vector(0.57f, 0f, 0f, 0.82f) // 0.57 similar to Anna: under 0.6, over 0.55
        val corridor = MultiFaceRecognizer(config)
        val lecture = MultiFaceRecognizer(config.forMode(RecognitionMode.Class(setOf("IT-21"))))
        var c = corridor.frame(middle)
        var l = lecture.frame(middle)
        repeat(10) {
            c = corridor.frame(middle)
            l = lecture.frame(middle)
        }
        assertNull(c.nameOf(2))
        assertEquals("Anna", l.nameOf(2))
    }

    @Test
    fun someoneWhoIsNoLongerACandidateLosesTheName() {
        templates[1] = axis(0)
        val r = MultiFaceRecognizer(config)
        repeat(5) { r.frame(left) }
        assertNull(r.frame(left, candidates = listOf(ben, cara)).nameOf(1))
    }

    @Test
    fun confirmationsAreReportedForLearning() {
        templates[1] = axis(0)
        val r = MultiFaceRecognizer(config)
        repeat(4) { assertTrue(r.frame(left).confirmations.isEmpty()) }
        val c = r.frame(left).confirmations.single()
        assertEquals(anna, c.student)
        assertEquals(1, c.face.trackingId)
    }

    // ---------- Attendance rule (0.65, 8 checks in a row) ----------

    private fun MultiFaceRecognizer.Result.confirmedFor(trackingId: Int) =
        faces.first { it.face.trackingId == trackingId }.attendanceConfirmed

    @Test
    fun aNameThatIsGoodEnoughToShowIsNotGoodEnoughForAttendance() {
        templates[1] = vector(0.62f, 0f, 0f, 0.785f) // 0.62 like Anna: over 0.6 (shown), under 0.65 (attendance)
        val r = MultiFaceRecognizer(config)
        var result = r.frame(left, attendanceWanted = { true })
        repeat(30) { result = r.frame(left, attendanceWanted = { true }) }
        assertEquals("Anna", result.nameOf(1))
        assertFalse(result.confirmedFor(1))
    }

    @Test
    fun aStrongMatchMeetsTheAttendanceRuleAfterEightChecks() {
        templates[1] = axis(0)
        val r = MultiFaceRecognizer(config)
        repeat(7) { assertFalse(r.frame(left, attendanceWanted = { true }).confirmedFor(1)) }
        assertTrue(r.frame(left, attendanceWanted = { true }).confirmedFor(1))
    }

    @Test
    fun aNamedFaceWaitingForAttendanceIsCheckedEveryFrame() {
        templates[1] = axis(0)
        val r = MultiFaceRecognizer(config)
        repeat(5) { r.frame(left) } // named
        checkedIds.clear()
        repeat(3) { r.frame(left, attendanceWanted = { true }) }
        assertEquals(3, checkedIds.size) // not once a second
        repeat(3) { r.frame(left, attendanceWanted = { false }) }
        assertEquals(3, checkedIds.size)
    }

    @Test
    fun oneWeakCheckRestartsTheAttendanceCount() {
        templates[1] = axis(0)
        val r = MultiFaceRecognizer(config)
        repeat(7) { r.frame(left, attendanceWanted = { true }) }
        templates[1] = vector(0.62f, 0f, 0f, 0.785f)
        r.frame(left, attendanceWanted = { true })
        templates[1] = axis(0)
        repeat(7) { assertFalse(r.frame(left, attendanceWanted = { true }).confirmedFor(1)) }
        assertTrue(r.frame(left, attendanceWanted = { true }).confirmedFor(1))
    }

    @Test
    fun everyCheckIsReportedWithItsRunnerUp() {
        templates[2] = vector(1f, 0.95f) // Anna, nearly Ben
        val r = MultiFaceRecognizer(config)
        val check = r.frame(middle).checks.single().decision
        assertEquals("Anna", check.best!!.student.details.name)
        assertEquals("Ben", check.runnerUp!!.student.details.name)
    }
}
