package com.jim.studentlens

import android.app.AlertDialog
import android.net.Uri
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.jim.studentlens.attendance.AttendanceCsv
import com.jim.studentlens.attendance.AttendanceSession
import com.jim.studentlens.attendance.AttendanceStore
import com.jim.studentlens.display.GlassesHud
import com.jim.studentlens.recognition.RecognitionMode
import com.jim.studentlens.recognition.RecognitionPipeline
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The recognition mode and attendance, as the teacher uses them:
 *  - Mode: corridor (everyone on the phone) or class (chosen groups only).
 *  - Attendance, in class mode: while it is on, everyone named in view is
 *    marked present (✓ in the glasses). Turning it off closes the list, so
 *    latecomers are not added. Lists can be corrected by hand and exported as CSV.
 *
 * The chip at the top of the phone screen and the line at the top of the glasses
 * show what is going on; the attendance button only appears in class mode.
 * Create in onCreate (it registers the CSV "save as" screen).
 */
class ModeAndAttendance(
    private val activity: ComponentActivity,
    private val settings: AppSettings,
    private val students: StudentStore,
    private val attendance: AttendanceStore,
    private val pipeline: RecognitionPipeline,
    private val glassesHud: GlassesHud,
    private val diagnostics: Diagnostics,
    private val modeChip: TextView,
    private val attendanceButton: Button,
) {
    private var exportSession: AttendanceSession? = null

    // Android's "save as" screen: the teacher picks where the CSV goes (Downloads, Drive, …)
    private val exportCsv = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val session = exportSession ?: return@registerForActivityResult
        if (uri != null) writeCsv(uri, session)
    }

    /** Restores the last mode; an attendance list left open (app closed meanwhile) continues in class mode. */
    fun start() {
        pipeline.mode = settings.mode
        if (attendance.active != null) {
            if (settings.mode is RecognitionMode.Class) pipeline.attendance = ::markPresent
            else attendance.endActive(now())
        }
        refresh()
    }

    /** Updates the mode chip, the attendance button and the glasses' status line. Call on the main thread. */
    fun refresh() {
        val mode = pipeline.mode
        val people = mode.candidates(students.students).size
        val session = attendance.active
        modeChip.text = when (mode) {
            RecognitionMode.Corridor -> "● CORRIDOR · everyone ($people) ▾"
            is RecognitionMode.Class -> "● CLASS · ${mode.groups.sorted().joinToString()} " +
                (if (session != null) "· ✓ ${session.presentCount}/${session.roster.size}" else "($people)") + " ▾"
        }
        // Invisible rather than gone, so Enrol and Menu stay where they are
        attendanceButton.visibility = if (mode is RecognitionMode.Class) View.VISIBLE else View.INVISIBLE
        attendanceButton.isActivated = session != null
        attendanceButton.text = session?.let { "● ${it.presentCount}/${it.roster.size}" } ?: "Attendance"
        glassesHud.setStatusLine(session?.let { "ATTENDANCE ${it.presentCount}/${it.roster.size}" })
    }

    // ---------- Mode ----------

    fun chooseMode() {
        AlertDialog.Builder(activity)
            .setTitle("Mode")
            .setItems(arrayOf(
                "Corridor – recognise everyone on this phone",
                "Class – only the groups in this lecture…",
            )) { _, which -> if (which == 0) setMode(RecognitionMode.Corridor) else chooseGroups() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun chooseGroups() {
        val counts = students.students.groupingBy { it.details.group }.eachCount().toSortedMap()
        if (counts.isEmpty()) {
            toast("No students enrolled yet")
            return
        }
        val groups = counts.keys.toList()
        val previous = (pipeline.mode as? RecognitionMode.Class)?.groups ?: settings.classGroups
        val checked = BooleanArray(groups.size) { groups[it] in previous }
        AlertDialog.Builder(activity)
            .setTitle("Groups in this lecture")
            .setMultiChoiceItems(groups.map { "$it  (${counts[it]})" }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Start class mode") { _, _ ->
                val chosen = groups.filterIndexed { i, _ -> checked[i] }.toSet()
                if (chosen.isEmpty()) toast("Choose at least one group") else setMode(RecognitionMode.Class(chosen))
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setMode(mode: RecognitionMode) {
        if (attendance.active != null && mode != pipeline.mode) {
            stopAttendance(showList = false)
            toast("Attendance stopped – the mode changed")
        }
        settings.mode = mode
        pipeline.mode = mode
        diagnostics.log("mode: $mode")
        refresh()
    }

    // ---------- Attendance ----------

    /** The attendance button: starts taking attendance, or – while it runs – offers the list and stopping. */
    fun onAttendanceButton() {
        val session = attendance.active ?: return startAttendance()
        AlertDialog.Builder(activity)
            .setTitle("Attendance: ${session.presentCount} of ${session.roster.size} present")
            .setItems(arrayOf("Show the list", "Stop taking attendance")) { _, which ->
                if (which == 0) showSession(session.id) else stopAttendance(showList = true)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun startAttendance() {
        val mode = pipeline.mode
        if (mode !is RecognitionMode.Class) {
            AlertDialog.Builder(activity)
                .setMessage("Attendance is taken in class mode. Choose the lecture's groups first.")
                .setPositiveButton("Choose groups") { _, _ -> chooseGroups() }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        val expected = mode.candidates(students.students)
        if (expected.isEmpty()) {
            toast("Nobody is enrolled in these groups")
            return
        }
        attendance.start(mode.groups, expected, now())
        pipeline.attendance = ::markPresent
        diagnostics.log("attendance started: ${mode.groups.sorted().joinToString()} (${expected.size} expected)")
        toast("Taking attendance – look at each student until a ✓ appears")
        refresh()
    }

    private fun stopAttendance(showList: Boolean) {
        val session = attendance.active ?: return
        pipeline.attendance = null
        attendance.endActive(now())
        diagnostics.log("attendance stopped: ${attendance.sessions.first { it.id == session.id }.presentCount}/${session.roster.size} present")
        refresh()
        if (showList) showSession(session.id)
    }

    /** Called by the pipeline (camera thread) for every named face while attendance is on. */
    private fun markPresent(student: Student): Boolean {
        val before = attendance.active?.marks?.containsKey(student.id)
        val present = attendance.markPresent(student.id, now())
        if (present && before == false) {
            activity.runOnUiThread {
                diagnostics.log("present: ${student.details.name}")
                refresh()
            }
        }
        return present
    }

    fun showSessions() {
        val sessions = attendance.sessions
        if (sessions.isEmpty()) {
            toast("No attendance lists yet")
            return
        }
        val rows = sessions.map {
            "${DATE_TIME.format(Date(it.startedAtMs))} · ${it.groups.joinToString()} · " +
                "${it.presentCount}/${it.roster.size} present" + if (it.isActive) " (now)" else ""
        }
        AlertDialog.Builder(activity)
            .setTitle("Attendance lists")
            .setItems(rows.toTypedArray()) { _, i -> showSession(sessions[i].id) }
            .setNegativeButton("Close", null)
            .show()
    }

    /** Everyone expected, ticked when present. Ticking or unticking corrects the list by hand. */
    private fun showSession(sessionId: String) {
        val session = attendance.sessions.firstOrNull { it.id == sessionId } ?: return
        val rows = session.roster.map { r ->
            val mark = session.marks[r.studentId]
            val how = when {
                mark == null -> ""
                mark.manual -> "  · ${TIME.format(Date(mark.atMs))} by hand"
                else -> "  · ${TIME.format(Date(mark.atMs))}"
            }
            "${r.name} (${r.group})$how"
        }
        val checked = BooleanArray(session.roster.size) { session.roster[it].studentId in session.marks }
        AlertDialog.Builder(activity)
            .setTitle("${DATE_TIME.format(Date(session.startedAtMs))} · ${session.presentCount}/${session.roster.size} present")
            .setMultiChoiceItems(rows.toTypedArray(), checked) { _, i, present ->
                attendance.setPresent(session.id, session.roster[i].studentId, present, now())
                refresh()
            }
            .setPositiveButton("Export CSV") { _, _ -> export(session.id) }
            .setNeutralButton("Delete") { _, _ -> confirmDelete(session.id) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun confirmDelete(sessionId: String) {
        AlertDialog.Builder(activity)
            .setMessage("Delete this attendance list?")
            .setPositiveButton("Delete") { _, _ ->
                if (attendance.active?.id == sessionId) pipeline.attendance = null
                attendance.delete(sessionId)
                refresh()
            }
            .setNegativeButton("Keep", null)
            .show()
    }

    private fun export(sessionId: String) {
        val session = attendance.sessions.firstOrNull { it.id == sessionId } ?: return
        exportSession = session
        exportCsv.launch(AttendanceCsv.fileName(session))
    }

    private fun writeCsv(uri: Uri, session: AttendanceSession) {
        try {
            activity.contentResolver.openOutputStream(uri)!!.use {
                it.write((AttendanceCsv.BYTE_ORDER_MARK + AttendanceCsv.build(session)).toByteArray())
            }
            toast("Attendance exported")
        } catch (e: Exception) {
            diagnostics.log("CSV export failed: $e")
            toast("Could not save the file")
        }
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private fun now() = System.currentTimeMillis()

    private companion object {
        val DATE_TIME = SimpleDateFormat("d MMM HH:mm", Locale.getDefault())
        val TIME = SimpleDateFormat("HH:mm", Locale.getDefault())
    }
}
