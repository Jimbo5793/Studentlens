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
import com.jim.studentlens.attendance.AttendanceTaker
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
 *  - Attendance, in class mode: while it is on, names are shown as usual, but
 *    only faces that meet the stricter attendance rule are marked present
 *    (✓ in the glasses). Uncertain matches go on a review list for the teacher
 *    to confirm – never marked automatically. Turning attendance off closes the
 *    list, so latecomers are not added. Lists can be corrected by hand and
 *    exported as CSV.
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
            if (settings.mode is RecognitionMode.Class) pipeline.attendance = taker
            else attendance.endActive(now())
        }
        refresh()
    }

    /** Updates the mode chip, the attendance button and the glasses' status line. Call on the main thread. */
    fun refresh() {
        val mode = pipeline.mode
        val people = mode.candidates(students.students).size
        val session = attendance.active
        val toReview = session?.toReview(attendance.reviewMinChecks)?.size ?: 0
        modeChip.text = when (mode) {
            RecognitionMode.Corridor -> "● CORRIDOR · everyone ($people) ▾"
            is RecognitionMode.Class -> "● CLASS · ${mode.groups.sorted().joinToString()} " +
                (if (session != null) "· ✓ ${session.presentCount}/${session.roster.size}" else "($people)") +
                (if (toReview > 0) " · ? $toReview" else "") + " ▾"
        }
        // Invisible rather than gone, so Enrol and Menu stay where they are
        attendanceButton.visibility = if (mode is RecognitionMode.Class) View.VISIBLE else View.INVISIBLE
        attendanceButton.isActivated = session != null
        attendanceButton.text = session?.let { "● ${it.presentCount}/${it.roster.size}" } ?: "Attendance"
        glassesHud.setStatusLine(session?.let {
            "ATTENDANCE ${it.presentCount}/${it.roster.size}" + if (toReview > 0) " · $toReview TO REVIEW" else ""
        })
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

    /** The attendance button: starts taking attendance, or – while it runs – offers the list, the review list and stopping. */
    fun onAttendanceButton() {
        val session = attendance.active ?: return startAttendance()
        val toReview = session.toReview(attendance.reviewMinChecks).size
        val actions = listOfNotNull(
            "Show the list" to { showSession(session.id) },
            if (toReview > 0) "Review uncertain ($toReview)" to { showReviews(session.id) } else null,
            "Stop taking attendance" to { stopAttendance(showList = true) },
        )
        AlertDialog.Builder(activity)
            .setTitle("Attendance: ${session.presentCount} of ${session.roster.size} present")
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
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
        pipeline.attendance = taker
        diagnostics.log("attendance started: ${mode.groups.sorted().joinToString()} (${expected.size} expected)")
        toast("Taking attendance – look at each student until a ✓ appears")
        refresh()
    }

    private fun stopAttendance(showList: Boolean) {
        val session = attendance.active ?: return
        pipeline.attendance = null
        attendance.endActive(now())
        val ended = attendance.sessions.first { it.id == session.id }
        val toReview = ended.toReview(attendance.reviewMinChecks).size
        diagnostics.log("attendance stopped: ${ended.presentCount}/${session.roster.size} present, $toReview to review")
        refresh()
        // Uncertain matches first: the teacher decides about them while the lecture is fresh in mind
        if (showList) if (toReview > 0) showReviews(session.id) else showSession(session.id)
    }

    /** Called by the pipeline on the camera thread while attendance is on. */
    private val taker = object : AttendanceTaker {
        override fun isWaiting(studentId: String): Boolean {
            val session = attendance.active ?: return false
            return studentId !in session.marks && session.roster.any { it.studentId == studentId }
        }

        override fun isPresent(studentId: String): Boolean = attendance.active?.marks?.containsKey(studentId) == true

        override fun markPresent(student: Student) {
            val before = attendance.active?.marks?.containsKey(student.id)
            if (attendance.markPresent(student.id, now()) && before == false) {
                activity.runOnUiThread {
                    diagnostics.log("present: ${student.details.name}")
                    refresh()
                }
            }
        }

        override fun noteUncertain(student: Student, score: Float, lookAlike: Student?) {
            if (attendance.noteUncertain(student.id, score, lookAlike?.details?.name, now())) {
                activity.runOnUiThread {
                    diagnostics.log("to review: ${student.details.name} (%.2f)".format(Locale.US, score))
                    refresh()
                }
            }
        }
    }

    // ---------- Review list: uncertain matches, decided by the teacher ----------

    /** Everyone a face looked like without meeting the attendance rule. Tapping one asks the teacher. */
    private fun showReviews(sessionId: String) {
        val session = attendance.sessions.firstOrNull { it.id == sessionId } ?: return
        val pending = session.toReview(attendance.reviewMinChecks)
        if (pending.isEmpty()) {
            toast("Nothing left to review")
            refresh()
            return
        }
        val rows = pending.map { (r, review) ->
            "${r.name} (${r.group}) · best %.2f".format(Locale.US, review.bestScore) +
                (review.lookAlike?.let { " · also like $it" } ?: "")
        }
        AlertDialog.Builder(activity)
            .setTitle("Not sure enough to mark – was this person here?")
            .setItems(rows.toTypedArray()) { _, i -> askAbout(sessionId, pending[i].first.studentId) }
            .setPositiveButton("Show the list") { _, _ -> showSession(sessionId) }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun askAbout(sessionId: String, studentId: String) {
        val session = attendance.sessions.firstOrNull { it.id == sessionId } ?: return
        val r = session.roster.firstOrNull { it.studentId == studentId } ?: return
        val review = session.reviews[studentId] ?: return
        val message = buildString {
            append("A face looked like ${r.name} (best match %.2f, ${review.checks} checks, last at ${TIME.format(Date(review.lastAtMs))})".format(Locale.US, review.bestScore))
            append(", but not clearly enough to mark them present automatically.")
            review.lookAlike?.let { append("\n\nIt looked almost as much like $it.") }
        }
        AlertDialog.Builder(activity)
            .setTitle("Was ${r.name} here?")
            .setMessage(message)
            .setPositiveButton("Present") { _, _ ->
                attendance.confirmReview(sessionId, studentId, now())
                diagnostics.log("review: ${r.name} confirmed present")
                refresh()
                showReviews(sessionId)
            }
            .setNeutralButton("Not present") { _, _ ->
                attendance.dismissReview(sessionId, studentId)
                diagnostics.log("review: ${r.name} dismissed")
                refresh()
                showReviews(sessionId)
            }
            .setNegativeButton("Later") { _, _ -> showReviews(sessionId) }
            .show()
    }

    fun showSessions() {
        val sessions = attendance.sessions
        if (sessions.isEmpty()) {
            toast("No attendance lists yet")
            return
        }
        val rows = sessions.map {
            val toReview = it.toReview(attendance.reviewMinChecks).size
            "${DATE_TIME.format(Date(it.startedAtMs))} · ${it.groups.joinToString()} · " +
                "${it.presentCount}/${it.roster.size} present" +
                (if (toReview > 0) " · $toReview to review" else "") + if (it.isActive) " (now)" else ""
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
                mark.reviewed -> "  · ${TIME.format(Date(mark.atMs))} reviewed"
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
            .setNeutralButton("More…") { _, _ -> moreFor(session.id) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun moreFor(sessionId: String) {
        val session = attendance.sessions.firstOrNull { it.id == sessionId } ?: return
        val toReview = session.toReview(attendance.reviewMinChecks).size
        val actions = listOfNotNull(
            if (toReview > 0) "Review uncertain ($toReview)" to { showReviews(sessionId) } else null,
            "Delete this list" to { confirmDelete(sessionId) },
        )
        AlertDialog.Builder(activity)
            .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
            .setNegativeButton("Back") { _, _ -> showSession(sessionId) }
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
