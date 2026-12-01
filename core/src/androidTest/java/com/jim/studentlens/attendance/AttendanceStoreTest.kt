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
}
