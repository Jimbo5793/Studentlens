package com.jim.studentlens.attendance

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Turns an attendance list into a CSV file (opens in Excel, Google Sheets, LibreOffice):
 *
 *   Name,Group,Year,Status,Time,Method,Snapshots
 *   Anna Smith,9725003,2,Present,09:03:12,Live view,2
 *   Ben Jones,9725003,2,Absent,,,0
 *   Cara Lee,9725003,2,Present,09:41:05,Reviewed,0
 *   Dan Wu,9725003,2,Present,09:05:40,Snapshot 1,3
 *
 * Method: Live view (seen in the glasses, strict attendance rule), Snapshot N
 * (found in room photo N), Focus (the teacher made a ring around them and they
 * were recognised), Manual (ticked by hand), Reviewed (an uncertain match the
 * teacher confirmed). Snapshots: in how many room photos the person
 * was recognised. Absent rows are the "not found" list.
 *
 * Everyone expected is listed, present or not, sorted by group and name.
 */
object AttendanceCsv {

    /** Makes Excel read the file as UTF-8, so names with accents or other alphabets show correctly. */
    const val BYTE_ORDER_MARK = "﻿"

    fun build(session: AttendanceSession, timeZone: TimeZone = TimeZone.getDefault()): String {
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).apply { this.timeZone = timeZone }
        return buildString {
            appendLine("Name,Group,Year,Status,Time,Method,Snapshots")
            for (r in session.roster.sortedWith(compareBy({ it.group }, { it.name.lowercase() }))) {
                val mark = session.marks[r.studentId]
                val row = listOf(
                    r.name,
                    r.group,
                    if (r.isStaff) "Staff" else r.year?.toString() ?: "",
                    if (mark != null) "Present" else "Absent",
                    mark?.let { time.format(Date(it.atMs)) } ?: "",
                    when {
                        mark == null -> ""
                        mark.reviewed -> "Reviewed"
                        mark.manual -> "Manual"
                        mark.snapshot != null -> "Snapshot ${mark.snapshot}"
                        mark.focused -> "Focus"
                        else -> "Live view"
                    },
                    (session.sightings[r.studentId] ?: 0).toString(),
                )
                appendLine(row.joinToString(",") { escape(it) })
            }
        }
    }

    /** e.g. "attendance_9725003_2026-12-01_0903.csv" */
    fun fileName(session: AttendanceSession, timeZone: TimeZone = TimeZone.getDefault()): String {
        val date = SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).apply { this.timeZone = timeZone }
        val groups = session.groups.joinToString("+").replace(Regex("[^A-Za-z0-9()+\\-]"), "")
        return "attendance_${groups}_${date.format(Date(session.startedAtMs))}.csv"
    }

    /**
     * Quotes a value containing a comma, quote or line break, doubling any quotes inside.
     * A value starting with = + @ would run as a formula in a spreadsheet, so it gets a ' in front.
     */
    private fun escape(raw: String): String {
        val value = if (raw.firstOrNull() in FORMULA_STARTS) "'$raw" else raw
        return if (value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }

    private val FORMULA_STARTS = setOf('=', '+', '@', '\t')
}
