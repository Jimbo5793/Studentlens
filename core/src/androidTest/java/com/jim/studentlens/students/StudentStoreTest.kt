package com.jim.studentlens.students

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jim.studentlens.recognition.TestData.axis
import com.jim.studentlens.recognition.TestData.student
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Runs in the test app's own storage, never the real app's student list. */
@RunWith(AndroidJUnit4::class)
class StudentStoreTest {

    private lateinit var dir: File
    private val file get() = File(dir, StudentStore.FILE_NAME)

    @Before
    fun setUp() {
        dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "store-test").apply {
            deleteRecursively()
            mkdirs()
        }
    }

    @After
    fun tearDown() {
        dir.setWritable(true)
        dir.deleteRecursively()
    }

    private fun corruptCopies() = dir.listFiles()!!.filter { it.name.startsWith("students.corrupt-") }

    @Test
    fun noFileMeansNoStudentsAndNoProblem() {
        val store = StudentStore(dir)
        assertTrue(store.students.isEmpty())
        assertNull(store.loadProblem)
    }

    @Test
    fun savedStudentsComeBackUnchanged() {
        val anna = student("1", "Anna", axis(0), axis(1))
        assertTrue(StudentStore(dir).add(anna))

        val loaded = StudentStore(dir)
        assertNull(loaded.loadProblem)
        val back = loaded.students.single()
        assertEquals(anna.details, back.details)
        assertEquals(anna.source, back.source)
        assertEquals(2, back.templates.size)
        assertArrayEquals(axis(1), back.templates[1].embedding, 0f)
    }

    @Test
    fun updateAndDeleteAreSaved() {
        val store = StudentStore(dir)
        store.add(student("1", "Anna", axis(0)))
        store.add(student("2", "Ben", axis(1)))
        store.update(student("1", "Anna", axis(0), axis(2)))
        store.delete("2")

        val loaded = StudentStore(dir).students
        assertEquals(listOf("Anna"), loaded.map { it.details.name })
        assertEquals(2, loaded.single().templates.size)
    }

    @Test
    fun garbageFileDoesNotCrashAndIsKept() {
        file.writeText("{ this is not json")
        val store = StudentStore(dir)
        assertTrue(store.students.isEmpty())
        assertNotNull(store.loadProblem)
        assertEquals("{ this is not json", corruptCopies().single().readText())
    }

    @Test
    fun emptyFileDoesNotCrash() {
        file.writeText("")
        val store = StudentStore(dir)
        assertTrue(store.students.isEmpty())
        assertNotNull(store.loadProblem)
    }

    @Test
    fun fileCutOffHalfwayDoesNotCrash() {
        StudentStore(dir).add(student("1", "Anna", axis(0)))
        val text = file.readText()
        file.writeText(text.substring(0, text.length / 2))
        val store = StudentStore(dir)
        assertTrue(store.students.isEmpty())
        assertNotNull(store.loadProblem)
    }

    @Test
    fun oneBrokenStudentDoesNotLoseTheOthers() {
        val store = StudentStore(dir)
        store.add(student("1", "Anna", axis(0)))
        store.add(student("2", "Ben", axis(1)))
        val root = JSONObject(file.readText())
        root.getJSONArray("students").getJSONObject(0).remove("name")
        file.writeText(root.toString())

        val loaded = StudentStore(dir)
        assertEquals(listOf("Ben"), loaded.students.map { it.details.name })
        assertTrue(loaded.loadProblem!!.contains("1 could not be read"))
        assertEquals(1, corruptCopies().size)
    }

    @Test
    fun damagedTemplatesAreSkippedButTheStudentIsKept() {
        StudentStore(dir).add(student("1", "Anna", axis(0), axis(1), axis(2)))
        val root = JSONObject(file.readText())
        val templates = root.getJSONArray("students").getJSONObject(0).getJSONArray("templates")
        templates.getJSONObject(0).put("embedding", JSONArray(listOf(1.0, 2.0)))  // wrong length
        templates.getJSONObject(1).put("embedding", "not numbers")
        file.writeText(root.toString())

        val loaded = StudentStore(dir)
        val anna = loaded.students.single()
        assertEquals(1, anna.templates.size)
        assertArrayEquals(axis(2), anna.templates[0].embedding, 0f)
        assertTrue(loaded.loadProblem!!.contains("2 damaged face templates"))
    }

    @Test
    fun unknownSourceFallsBackInsteadOfFailing() {
        StudentStore(dir).add(student("1", "Anna", axis(0)))
        val root = JSONObject(file.readText())
        root.getJSONArray("students").getJSONObject(0).put("source", "SOMETHING_NEW")
        file.writeText(root.toString())

        val loaded = StudentStore(dir)
        assertEquals(EnrolmentSource.MULTI_CAPTURE, loaded.students.single().source)
        assertNull(loaded.loadProblem)
    }

    @Test
    fun saveFailureIsReportedNotThrown() {
        val store = StudentStore(dir)
        dir.setWritable(false) // like a full or broken storage: nothing can be written
        assertFalse(store.add(student("1", "Anna", axis(0))))
        assertEquals(1, store.students.size) // still usable for this session
    }

    @Test
    fun duplicateNamesAreFoundIgnoringCaseAndSpaces() {
        val store = StudentStore(dir)
        store.add(student("1", "Jim O'Brien", axis(0)))
        assertEquals("1", store.findByName("  jim   o'brien ")?.id)
        assertNull(store.findByName("Jim"))
    }
}
