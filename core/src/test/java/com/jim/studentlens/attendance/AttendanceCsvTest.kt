package com.jim.studentlens.attendance

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TimeZone

class AttendanceCsvTest {

    private val utc = TimeZone.getTimeZone("UTC")
    private val nineOClock = 9 * 3600_000L // 1970-01-01 09:00:00 UTC

    private val session = AttendanceSession(
        id = "s1",
        groups = listOf("9725003", "9723005(a)"),
        startedAtMs = nineOClock,
        endedAtMs = nineOClock + 600_000,
        roster = listOf(
            RosterEntry("b", "Ben Jones", "9725003", 2, false),
            RosterEntry("a", "Anna Smith", "9725003", 2, false),
            RosterEntry("d", "Prof. Denis", "9723005(a)", null, true),
            RosterEntry("o", "O'Brien, Jim \"JB\"", "9725003", 1, false),
        ),
        marks = mapOf(
            "a" to Mark(nineOClock + 72_000, manual = false),
            "d" to Mark(nineOClock + 125_000, manual = true),
        ),
    )

    @Test
    fun everyoneIsListedPresentOrAbsentSortedByGroupAndName() {
        assertEquals(
            listOf(
                "Name,Group,Year,Status,Time,Method,Snapshots",
                "Prof. Denis,9723005(a),Staff,Present,09:02:05,Manual,0",
                "Anna Smith,9725003,2,Present,09:01:12,Live view,0",
                "Ben Jones,9725003,2,Absent,,,0",
                "\"O'Brien, Jim \"\"JB\"\"\",9725003,1,Absent,,,0",
            ).joinToString("\n") + "\n",
            AttendanceCsv.build(session, utc),
        )
    }

    @Test
    fun namesThatLookLikeFormulasAreDefused() {
        val evil = session.copy(roster = listOf(RosterEntry("x", "=HYPERLINK(\"x\")", "1", 1, false)), marks = emptyMap())
        val row = AttendanceCsv.build(evil, utc).lines()[1]
        assertEquals("\"'=HYPERLINK(\"\"x\"\")\",1,1,Absent,,,0", row)
    }

    @Test
    fun fileNameHasGroupsAndDate() {
        assertEquals("attendance_9725003+9723005(a)_1970-01-01_0900.csv", AttendanceCsv.fileName(session, utc))
    }

    @Test
    fun aConfirmedUncertainMatchIsListedAsReviewed() {
        val reviewed = session.copy(marks = mapOf("b" to Mark(nineOClock + 300_000, manual = true, reviewed = true)))
        val row = AttendanceCsv.build(reviewed, utc).lines().first { it.startsWith("Ben") }
        assertEquals("Ben Jones,9725003,2,Present,09:05:00,Reviewed,0", row)
    }

    @Test
    fun snapshotsAreNamedAndCounted() {
        val withShots = session.copy(
            marks = mapOf("b" to Mark(nineOClock + 60_000, manual = false, snapshot = 2)),
            sightings = mapOf("b" to 3, "a" to 1),
        )
        val rows = AttendanceCsv.build(withShots, utc).lines()
        assertEquals("Ben Jones,9725003,2,Present,09:01:00,Snapshot 2,3", rows.first { it.startsWith("Ben") })
        assertEquals("Anna Smith,9725003,2,Absent,,,1", rows.first { it.startsWith("Anna") })
    }

    @Test
    fun ringFocusIsNamedFocus() {
        val focused = session.copy(marks = mapOf("b" to Mark(nineOClock + 120_000, manual = false, focused = true)))
        val row = AttendanceCsv.build(focused, utc).lines().first { it.startsWith("Ben") }
        assertEquals("Ben Jones,9725003,2,Present,09:02:00,Focus,0", row)
    }
}
