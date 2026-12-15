package com.jim.studentlens.snapshot

import com.jim.studentlens.debug.FaceLogCsv
import com.jim.studentlens.debug.FaceLogEntry
import com.jim.studentlens.debug.HeatGrid
import com.jim.studentlens.recognition.Candidate
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotRulesTest {

    // ---------- Tiles ----------

    @Test
    fun tilesCoverTheWholePhotoAndOverlap() {
        val tiles = Tiling.tiles(3264, 2448, maxTile = 1100, overlap = 0.25f)
        assertEquals(12, tiles.size) // 4 across, 3 down
        assertTrue(tiles.all { it.width == 1100 && it.height == 1100 })
        assertEquals(3264, tiles.maxOf { it.right })
        assertEquals(2448, tiles.maxOf { it.bottom })
        // Neighbours overlap by at least a quarter of a tile
        val row = tiles.filter { it.top == 0 }.sortedBy { it.left }
        row.zipWithNext().forEach { (a, b) -> assertTrue(a.right - b.left >= 275) }
    }

    @Test
    fun aSmallImageIsOneTile() {
        assertEquals(listOf(Box(0, 0, 800, 600)), Tiling.tiles(800, 600, maxTile = 1100, overlap = 0.25f))
    }

    @Test
    fun theSameFaceFromTwoTilesIsKeptOnceTheWholeCopyWins() {
        val found = listOf(
            Tiling.Found(Box(1000, 500, 1100, 620), atTileEdge = true, hasLandmarks = true),  // cut at a tile edge
            Tiling.Found(Box(1000, 500, 1120, 620), atTileEdge = false, hasLandmarks = true), // whole
            Tiling.Found(Box(2000, 500, 2120, 620), atTileEdge = false, hasLandmarks = false), // someone else
        )
        assertEquals(listOf(1, 2), Tiling.keepDistinct(found))
    }

    // ---------- Each student once ----------

    private fun student(id: String) = Student(id, StudentDetails(id, "IT-21", 2), EnrolmentSource.GALLERY_PHOTO, emptyList())
    private val anna = student("anna")
    private val ben = student("ben")
    private val cara = student("cara")

    private fun ranked(vararg c: Pair<Student, Float>) = c.map { Candidate(it.first, it.second) }.sortedByDescending { it.score }

    @Test
    fun everyStudentGoesToOneFaceTheBestFirst() {
        val faces = listOf(
            ranked(anna to 0.72f, ben to 0.30f),
            ranked(anna to 0.80f, cara to 0.20f), // Anna, more so
            ranked(ben to 0.75f, anna to 0.20f),
        )
        val a = SnapshotAssignment.assign(faces, minScore = 0.5f, strictScore = 0.7f, minMargin = 0.1f)
        assertEquals(listOf(1, 2), a.map { it.faceIndex }) // face 0 gets nobody: Anna is taken, Ben too
        assertEquals("anna", a[0].student.id)
        assertEquals("ben", a[1].student.id)
    }

    @Test
    fun twoFacesAlmostEquallyLikeOneStudentAreNotConfident() {
        val faces = listOf(ranked(anna to 0.78f), ranked(anna to 0.74f))
        val a = SnapshotAssignment.assign(faces, 0.5f, 0.7f, 0.1f).single()
        assertEquals(0, a.faceIndex)
        assertFalse(a.confident)
    }

    @Test
    fun confidentNeedsTheStrictScoreAndAClearMargin() {
        val a = SnapshotAssignment.assign(
            listOf(ranked(anna to 0.8f, ben to 0.75f), ranked(cara to 0.65f), ranked(ben to 0.85f, cara to 0.1f)),
            0.5f, 0.7f, 0.1f,
        )
        val byStudent = a.associateBy { it.student.id }
        assertFalse(byStudent.getValue("anna").confident) // look-alike Ben
        assertEquals("ben", byStudent.getValue("anna").lookAlike?.id)
        assertFalse(byStudent.getValue("cara").confident) // under 0.7: review
        assertTrue(byStudent.getValue("ben").confident)
    }

    // ---------- Reasons ----------

    private val limits = IssueLimits(
        minFacePx = 48, darkBelow = 60f, brightAbove = 200f, flatBelow = 20f, blurBelow = 50f,
        maxYawDegrees = 35f, maxPitchDegrees = 30f, strictScore = 0.7f, reviewMinScore = 0.5f, minMargin = 0.1f,
    )
    private val good = FaceMeasure(120, 120f, 50f, 200f, 0f, 0f, hasLandmarks = true, clipped = false)

    @Test
    fun theImageProblemIsNamed() {
        assertEquals(FaceIssue.TOO_FAR, FaceIssues.classify(good.copy(sizePx = 30), null, null, false, limits))
        assertEquals(FaceIssue.TOO_DARK, FaceIssues.classify(good.copy(brightness = 40f), 0.4f, 0.1f, false, limits))
        assertEquals(FaceIssue.BLURRY, FaceIssues.classify(good.copy(sharpness = 10f), 0.4f, 0.1f, false, limits))
        assertEquals(FaceIssue.TURNED_AWAY, FaceIssues.classify(good.copy(yawDegrees = -50f), 0.4f, 0.1f, false, limits))
        assertEquals(FaceIssue.COVERED, FaceIssues.classify(good.copy(hasLandmarks = false), 0.4f, 0.1f, false, limits))
        assertEquals(FaceIssue.CUT_OFF, FaceIssues.classify(good.copy(clipped = true, sizePx = 10), 0.4f, 0.1f, false, limits))
    }

    @Test
    fun aGoodPictureFailsOnlyForMatchingReasons() {
        assertEquals(FaceIssue.NONE, FaceIssues.classify(good, 0.9f, 0.5f, true, limits))
        assertEquals(FaceIssue.LOOK_ALIKE, FaceIssues.classify(good, 0.8f, 0.05f, false, limits))
        assertEquals(FaceIssue.UNCERTAIN, FaceIssues.classify(good, 0.6f, 0.3f, false, limits))
        assertEquals(FaceIssue.NOT_RECOGNISED, FaceIssues.classify(good, 0.3f, 0.3f, false, limits))
        assertNull(FaceIssues.imageProblem(good, limits))
    }

    // ---------- Heat map ----------

    @Test
    fun theGridCountsFacesPerAreaWithTheMainReason() {
        val grid = HeatGrid(columns = 4, rows = 2)
        grid.add(0.1f, 0.1f, FaceIssue.TOO_DARK)
        grid.add(0.15f, 0.2f, FaceIssue.TOO_DARK)
        grid.add(0.2f, 0.3f, FaceIssue.BLURRY)
        grid.add(0.1f, 0.4f, FaceIssue.NONE)
        grid.add(0.9f, 0.9f, FaceIssue.COVERED)
        val corner = grid.cell(0, 0)
        assertEquals(4, corner.faces)
        assertEquals(3, corner.failures)
        assertEquals(FaceIssue.TOO_DARK, corner.mainIssue)
        assertEquals(1, grid.cell(3, 1).occluded)
        assertEquals(0, grid.cell(1, 0).faces)
        assertNull(grid.cell(1, 0).mainIssue)
        assertEquals(5, grid.total)
    }

    @Test
    fun theLogCsvHasNumbersOnly() {
        val e = FaceLogEntry(
            1000, FaceLogEntry.Source.SNAPSHOT, 2, 3264, 2448, Box(100, 200, 160, 270), good.copy(sizePx = 60),
            rollDegrees = 3f, bestScore = 0.61f, margin = 0.2f, issue = FaceIssue.UNCERTAIN,
        )
        val lines = FaceLogCsv.entries(listOf(e)).trim().lines()
        assertEquals(2, lines.size)
        assertEquals(
            "1000,snapshot,2,3264,2448,100,200,160,270,0.040,0.096,60,0.000,0.000,3.000,120.000,50.000,200.000,1,0,0.610,0.200,uncertain",
            lines[1],
        )
    }
}
