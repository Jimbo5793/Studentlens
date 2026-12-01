package com.jim.studentlens

import android.graphics.Rect
import com.jim.studentlens.display.DebugInfo
import com.jim.studentlens.recognition.FaceResult
import com.jim.studentlens.recognition.TrackedFace
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognitionLogTest {

    private val lines = mutableListOf<String>()
    private var clock = 0L
    private val log = RecognitionLog(log = { lines += it }, now = { clock })

    private fun frame(status: String, name: String? = null, score: Float? = null) = DebugInfo(
        faceCount = if (status == "no face") 0 else 1,
        yawDegrees = null, pitchDegrees = null, sharpness = null,
        status = status, bestName = name, bestScore = score, secondBestScore = null, margin = null,
        detectionMs = 10, embeddingMs = null, matchingMs = null, totalMs = 40,
    )

    /** One frame every 100 ms for [seconds]. */
    private fun run(seconds: Int, info: DebugInfo) {
        repeat(seconds * 10) {
            clock += 100
            log.showDebug(info)
        }
    }

    private val anna = Student("1", StudentDetails("Anna", "IT-21", 2), EnrolmentSource.GALLERY_PHOTO, emptyList())

    @Test
    fun writesASummaryEveryFiveSeconds() {
        run(10, frame("agreeing 2/5", "Anna", 0.7f))
        assertEquals(2, lines.size)
        assertTrue(lines[0], lines[0].startsWith("last 5s: 50 frames, avg 40 ms | agreeing 50 | best: Anna avg 0.70 max 0.70 (50)"))
    }

    @Test
    fun idleTimeIsOneNoteInsteadOfManyLines() {
        run(120, frame("no face"))
        assertTrue("nothing written while idle", lines.isEmpty())
        run(5, frame("below threshold", "Anna", 0.4f))
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].startsWith("after 2m 0s with no faces | last 5s:"))
    }

    @Test
    fun aMixedWindowIsStillWritten() {
        run(4, frame("no face"))
        run(1, frame("not frontal (turn 40°)"))
        assertEquals(1, lines.size)
        assertTrue(lines[0], lines[0].contains("no face 40, not frontal 10"))
    }

    private val ben = Student("2", StudentDetails("Ben", "IT-21", 2), EnrolmentSource.GALLERY_PHOTO, emptyList())
    private fun named(vararg students: Student?) = students.map { TrackedFace(FaceResult(Rect()), it, "showing") }

    @Test
    fun namesAreWrittenWhenTheyAppearAndGo() {
        log.showFaces(named(anna, null), null, 640, 480)
        log.showFaces(named(anna, null), null, 640, 480)
        log.showFaces(named(anna, ben), null, 640, 480)
        log.showFaces(named(ben), null, 640, 480)
        log.showFaces(emptyList(), null, 640, 480)
        assertEquals(listOf("NAMED: Anna", "NAMED: Ben", "name gone: Anna", "name gone: Ben"), lines)
    }
}
