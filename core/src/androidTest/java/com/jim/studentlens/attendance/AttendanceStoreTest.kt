package com.jim.studentlens.attendance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jim.studentlens.recognition.TestData.axis
import com.jim.studentlens.recognition.TestData.student
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AttendanceStoreTest {

    private lateinit var dir: File
    private val anna = student("anna", "Anna", axis(0))
    private val ben = student("ben", "Ben", axis(1))
    private val cara = student("cara", "Cara", axis(2))

    @Before
    fun setUp() {
        dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "attendance-test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun marksOnlyExpectedPeopleWhileOpen() {
        val store = AttendanceStore(dir)
        store.start(listOf("IT-21"), listOf(anna, ben), 1000)
        assertTrue(store.markPresent("anna", 2000))
        assertTrue(store.markPresent("anna", 9000)) // already present: time unchanged
        assertFalse(store.markPresent("cara", 2000)) // not in this lecture
        val session = store.active!!
        assertEquals(1, session.presentCount)
        assertEquals(2000, session.marks.getValue("anna").atMs)
        assertFalse(session.marks.getValue("anna").manual)
    }

    @Test
    fun nobodyIsAddedAfterAttendanceStops() {
        val store = AttendanceStore(dir)
        store.start(listOf("IT-21"), listOf(anna, ben), 1000)
        store.markPresent("anna", 2000)
        store.endActive(3000)
        assertNull(store.active)
        assertFalse(store.markPresent("ben", 4000))
        val session = store.sessions.single()
        assertEquals(3000L, session.endedAtMs)
        assertEquals(setOf("anna"), session.marks.keys)
    }

    @Test
    fun startingANewListClosesTheOldOne() {
        val store = AttendanceStore(dir)
        store.start(listOf("A"), listOf(anna), 1000)
        store.start(listOf("B"), listOf(ben), 5000)
        assertEquals(2, store.sessions.size)
        assertEquals(listOf("B"), store.active!!.groups)
        assertEquals(5000L, store.sessions[1].endedAtMs)
    }

    @Test
    fun listsCanBeCorrectedByHandAfterwards() {
        val store = AttendanceStore(dir)
        val id = store.start(listOf("IT-21"), listOf(anna, ben), 1000).id
        store.markPresent("anna", 2000)
        store.endActive(3000)
        store.setPresent(id, "ben", true, 4000)
        store.setPresent(id, "anna", false, 4000)
        val marks = store.sessions.single().marks
        assertEquals(setOf("ben"), marks.keys)
        assertTrue(marks.getValue("ben").manual)
    }

    @Test
    fun theExpectedListDoesNotChangeWhenStudentsChangeLater() {
        val store = AttendanceStore(dir)
        store.start(listOf("IT-21"), listOf(anna, ben), 1000)
        // Deleting Ben from the phone later must not change this record
        assertEquals(listOf("Anna", "Ben"), store.active!!.roster.map { it.name })
    }

    @Test
    fun everythingIsSavedAndComesBack() {
        val store = AttendanceStore(dir)
        val id = store.start(listOf("IT-21", "9723005(a)"), listOf(anna, ben, cara), 1000).id
        store.markPresent("anna", 2000)
        store.setPresent(id, "cara", true, 2500)
        store.endActive(3000)
        store.flush()

        val loaded = AttendanceStore(dir)
        assertNull(loaded.loadProblem)
        val s = loaded.sessions.single()
        assertEquals(listOf("9723005(a)", "IT-21"), s.groups)
        assertEquals(3000L, s.endedAtMs)
        assertEquals(3, s.roster.size)
        assertEquals(2, s.presentCount)
        assertTrue(s.marks.getValue("cara").manual)
    }

    @Test
    fun anOpenListIsStillOpenAfterARestart() {
        val store = AttendanceStore(dir)
        store.start(listOf("IT-21"), listOf(anna), 1000)
        store.flush()
        assertNotNull(AttendanceStore(dir).active)
    }

    @Test
    fun manyQuickMarksFromAnotherThreadAreAllSaved() {
        val people = (1..50).map { student("s$it", "Student $it", axis(it)) }
        val store = AttendanceStore(dir)
        store.start(listOf("IT-21"), people, 1000)
        val t = Thread { people.forEach { store.markPresent(it.id, 2000) } }
        t.start(); t.join()
        store.flush()
        assertEquals(50, AttendanceStore(dir).sessions.single().presentCount)
    }

    @Test
    fun deletedListsAreGone() {
        val store = AttendanceStore(dir)
        val id = store.start(listOf("IT-21"), listOf(anna), 1000).id
        store.delete(id)
        store.flush()
        assertTrue(AttendanceStore(dir).sessions.isEmpty())
    }

    @Test
    fun aDamagedFileDoesNotCrashAndIsKept() {
        File(dir, AttendanceStore.FILE_NAME).writeText("{ not json")
        val store = AttendanceStore(dir)
        assertTrue(store.sessions.isEmpty())
        assertNotNull(store.loadProblem)
        assertEquals(1, dir.listFiles()!!.count { it.name.startsWith("attendance.corrupt-") })
    }

    // ---------- Review list ----------

    @Test
    fun anUncertainMatchGoesToReviewAfterThreeChecksAndIsNeverMarked() {
        val store = AttendanceStore(dir, reviewMinChecks = 3)
        store.start(listOf("IT-21"), listOf(anna, ben), 1000)
        assertFalse(store.noteUncertain("anna", 0.55f, null, 2000))
        assertFalse(store.noteUncertain("anna", 0.58f, "Ben", 2100))
        assertTrue(store.noteUncertain("anna", 0.52f, null, 2200)) // now on the list
        val session = store.active!!
        assertEquals(0, session.presentCount)
        val (entry, review) = session.toReview(3).single()
        assertEquals("anna", entry.studentId)
        assertEquals(3, review.checks)
        assertEquals(0.58f, review.bestScore)
        assertEquals("Ben", review.lookAlike) // from the best check
    }

    @Test
    fun peopleAlreadyPresentOrNotExpectedAreNotReviewed() {
        val store = AttendanceStore(dir, reviewMinChecks = 1)
        store.start(listOf("IT-21"), listOf(anna, ben), 1000)
        store.markPresent("anna", 1500)
        assertFalse(store.noteUncertain("anna", 0.55f, null, 2000))
        assertFalse(store.noteUncertain("cara", 0.55f, null, 2000))
        assertTrue(store.active!!.toReview(1).isEmpty())
    }

    @Test
    fun markingSomeoneLaterTakesThemOffTheReviewList() {
        val store = AttendanceStore(dir, reviewMinChecks = 1)
        store.start(listOf("IT-21"), listOf(anna), 1000)
        store.noteUncertain("anna", 0.55f, null, 2000)
        store.markPresent("anna", 3000)
        assertTrue(store.active!!.toReview(1).isEmpty())
    }

    @Test
    fun theTeacherConfirmsOrDismisses() {
        val store = AttendanceStore(dir, reviewMinChecks = 1)
        val id = store.start(listOf("IT-21"), listOf(anna, ben), 1000).id
        store.noteUncertain("anna", 0.55f, null, 2000)
        store.noteUncertain("ben", 0.55f, null, 2000)
        store.endActive(3000) // reviewed after the lecture
        store.confirmReview(id, "anna", 4000)
        store.dismissReview(id, "ben")
        val s = store.sessions.single()
        assertTrue(s.marks.getValue("anna").reviewed)
        assertTrue(s.marks.getValue("anna").manual)
        assertFalse("ben" in s.marks)
        assertTrue(s.toReview(1).isEmpty())
    }

    @Test
    fun aDismissedPersonDoesNotComeBack() {
        val store = AttendanceStore(dir, reviewMinChecks = 1)
        val id = store.start(listOf("IT-21"), listOf(anna), 1000).id
        store.noteUncertain("anna", 0.55f, null, 2000)
        store.dismissReview(id, "anna")
        assertFalse(store.noteUncertain("anna", 0.6f, null, 3000))
        assertTrue(store.active!!.toReview(1).isEmpty())
    }

    @Test
    fun reviewsAreSavedAndComeBack() {
        val store = AttendanceStore(dir, reviewMinChecks = 2)
        val id = store.start(listOf("IT-21"), listOf(anna, ben), 1000).id
        repeat(2) { store.noteUncertain("anna", 0.57f, "Ben", 2000) }
        store.noteUncertain("ben", 0.51f, null, 2000)
        store.confirmReview(id, "anna", 3000)
        store.flush()

        val s = AttendanceStore(dir, reviewMinChecks = 2).sessions.single()
        assertTrue(s.marks.getValue("anna").reviewed)
        assertEquals("Ben", s.reviews.getValue("anna").lookAlike)
        assertEquals(1, s.reviews.getValue("ben").checks)
    }

    // ---------- Snapshots ----------

    @Test
    fun aSnapshotMarksNewPeopleOnceAndCountsSightings() {
        val store = AttendanceStore(dir, reviewMinChecks = 3)
        store.start(listOf("IT-21"), listOf(anna, ben, cara), 1000)
        store.markPresent("anna", 1500) // seen live first
        val first = store.addSnapshot(2000, faces = 4, confident = listOf("anna", "ben"), uncertain = emptyList(), issues = mapOf("TOO_DARK" to 2))!!
        assertEquals(1, first.number)
        assertEquals(1, first.newlyPresent)
        val second = store.addSnapshot(3000, faces = 3, confident = listOf("ben"), uncertain = emptyList(), issues = emptyMap())!!
        assertEquals(0, second.newlyPresent)
        val s = store.active!!
        assertNull(s.marks.getValue("anna").snapshot) // live view first: stays so
        assertEquals(1, s.marks.getValue("ben").snapshot)
        assertEquals(mapOf("anna" to 1, "ben" to 2), s.sightings)
        assertEquals(listOf("cara"), s.notFound.map { it.studentId })
    }

    @Test
    fun oneUncertainSnapshotMatchIsEnoughToAskTheTeacher() {
        val store = AttendanceStore(dir, reviewMinChecks = 3)
        store.start(listOf("IT-21"), listOf(anna, ben), 1000)
        store.addSnapshot(2000, 2, confident = emptyList(), uncertain = listOf(Triple("ben", 0.62f, "Anna")), issues = emptyMap())
        val review = store.active!!.toReview(3).single()
        assertEquals("ben", review.first.studentId)
        assertEquals(0, store.active!!.presentCount) // never marked automatically
    }

    @Test
    fun snapshotsAreSavedAndComeBack() {
        val store = AttendanceStore(dir)
        store.start(listOf("IT-21"), listOf(anna, ben), 1000)
        store.addSnapshot(2000, 5, listOf("anna"), listOf(Triple("ben", 0.6f, null)), mapOf("BLURRY" to 1))
        store.flush()
        val s = AttendanceStore(dir).sessions.single()
        assertEquals(1, s.snapshots.single().newlyPresent)
        assertEquals(mapOf("BLURRY" to 1), s.snapshots.single().issues)
        assertEquals(1, s.marks.getValue("anna").snapshot)
        assertTrue(s.reviews.getValue("ben").fromSnapshot)
        assertEquals(mapOf("anna" to 1), s.sightings)
    }
}
