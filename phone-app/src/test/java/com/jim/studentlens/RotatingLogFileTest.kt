package com.jim.studentlens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.concurrent.thread

class RotatingLogFileTest {

    @get:Rule
    val folder = TemporaryFolder()

    private fun log(maxBytes: Long) = RotatingLogFile(File(folder.root, "diagnostics.log"), maxBytes)

    @Test
    fun writesLines() {
        val log = log(1000)
        log.append("one")
        log.append("two")
        assertEquals("one\ntwo\n", log.file.readText())
        assertFalse(log.previous.exists())
    }

    @Test
    fun startsAFreshFileWhenFullAndKeepsThePreviousOne() {
        val log = log(20)
        log.append("0123456789")  // 11 bytes
        log.append("abcdefghij")  // 22 bytes: full
        log.append("new")
        assertEquals("diagnostics.1.log", log.previous.name)
        assertEquals("0123456789\nabcdefghij\n", log.previous.readText())
        assertEquals("new\n", log.file.readText())
    }

    @Test
    fun neverKeepsMoreThanTwoFiles() {
        val log = log(100)
        repeat(1000) { log.append("line $it with some padding to fill the file") }
        val files = folder.root.listFiles()!!.map { it.name }.sorted()
        assertEquals(listOf("diagnostics.1.log", "diagnostics.log"), files)
        assertTrue(log.file.length() + log.previous.length() < 2 * 100 + 200)
        assertTrue(log.file.readText().trimEnd().endsWith("line 999 with some padding to fill the file"))
    }

    @Test
    fun linesFromSeveralThreadsAreNotMixed() {
        val log = log(10_000_000)
        (1..4).map { t -> thread { repeat(500) { log.append("thread $t line $it") } } }.forEach { it.join() }
        val lines = log.file.readLines()
        assertEquals(2000, lines.size)
        assertTrue(lines.all { it.matches(Regex("thread \\d line \\d+")) })
    }
}
