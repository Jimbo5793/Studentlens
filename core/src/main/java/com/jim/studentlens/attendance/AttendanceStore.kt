package com.jim.studentlens.attendance

import android.util.Log
import androidx.core.util.AtomicFile
import com.jim.studentlens.students.Student
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Someone expected at a lecture: a copy taken when attendance starts, so later changes to the class list don't alter old records. */
data class RosterEntry(
    val studentId: String,
    val name: String,
    val group: String,
    val year: Int?,
    val isStaff: Boolean,
) {
    companion object {
        fun of(s: Student) = RosterEntry(s.id, s.details.name, s.details.group, s.details.year, s.details.isStaff)
    }
}

/** When someone was marked present, and whether by face or by hand. */
data class Mark(val atMs: Long, val manual: Boolean)

/** One attendance list: a lecture's groups, who was expected, and who was marked present. */
data class AttendanceSession(
    val id: String,
    val groups: List<String>,
    val startedAtMs: Long,
    /** Null while attendance is still being taken. */
    val endedAtMs: Long?,
    val roster: List<RosterEntry>,
    /** Present people by student id. */
    val marks: Map<String, Mark>,
) {
    val isActive: Boolean get() = endedAtMs == null
    val presentCount: Int get() = roster.count { it.studentId in marks }
}

/**
 * Attendance lists, kept in attendance.json in the app's private storage.
 *
 * Changes take effect in memory at once and are written to the file by a
 * background thread, so marking someone present from the camera thread never
 * slows recognition down. Several quick changes become one write. Call
 * [flush] before the app may be closed (e.g. onStop) to make sure all is written.
 *
 * Like StudentStore, a damaged file never stops the app: the readable sessions
 * are kept, the original is copied aside, and [loadProblem] says what happened.
 *
 * Safe to use from any thread.
 */
class AttendanceStore(private val dir: File) {

    private val file = AtomicFile(File(dir, FILE_NAME))
    private val writer: ExecutorService = Executors.newSingleThreadExecutor()
    private val writeQueued = AtomicBoolean(false)

    var loadProblem: String? = null
        private set

    /** Newest first. */
    @get:Synchronized
    var sessions: List<AttendanceSession> = load()
        private set

    /** The list being taken right now, or null. */
    val active: AttendanceSession? @Synchronized get() = sessions.firstOrNull { it.isActive }

    /** Starts a new list for [groups], expecting [students]. Any list still open is ended first. */
    @Synchronized
    fun start(groups: Collection<String>, students: List<Student>, nowMs: Long): AttendanceSession {
        endActive(nowMs)
        val session = AttendanceSession(
            id = UUID.randomUUID().toString(),
            groups = groups.sorted(),
            startedAtMs = nowMs,
            endedAtMs = null,
            roster = students.map(RosterEntry::of).sortedWith(compareBy({ it.group }, { it.name.lowercase() })),
            marks = emptyMap(),
        )
        sessions = listOf(session) + sessions
        scheduleSave()
        return session
    }

    /** Stops the open list: nobody else is added. */
    @Synchronized
    fun endActive(nowMs: Long) {
        val current = active ?: return
        replace(current.copy(endedAtMs = nowMs))
    }

    /**
     * Marks [studentId] present in the open list (by face). Returns true when they
     * are present – also if they already were – and false when no list is open or
     * they are not expected at this lecture.
     */
    @Synchronized
    fun markPresent(studentId: String, nowMs: Long): Boolean {
        val current = active ?: return false
        if (studentId in current.marks) return true
        if (current.roster.none { it.studentId == studentId }) return false
        replace(current.copy(marks = current.marks + (studentId to Mark(nowMs, manual = false))))
        return true
    }

    /** Corrects a list by hand – the open one or an old one. */
    @Synchronized
    fun setPresent(sessionId: String, studentId: String, present: Boolean, nowMs: Long) {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        if (session.roster.none { it.studentId == studentId }) return
        val marks = if (present) session.marks + (studentId to (session.marks[studentId] ?: Mark(nowMs, manual = true)))
        else session.marks - studentId
        replace(session.copy(marks = marks))
    }

    @Synchronized
    fun delete(sessionId: String) {
        sessions = sessions.filter { it.id != sessionId }
        scheduleSave()
    }

    /** Waits until every change so far is in the file. */
    fun flush() {
        writer.submit { }.get(10, TimeUnit.SECONDS)
    }

    private fun replace(session: AttendanceSession) {
        sessions = sessions.map { if (it.id == session.id) session else it }
        scheduleSave()
    }

    /** At most one write waits in the queue; it writes whatever is newest when it runs. */
    private fun scheduleSave() {
        if (!writeQueued.compareAndSet(false, true)) return
        writer.execute {
            writeQueued.set(false)
            write(sessions)
        }
    }

    private fun write(snapshot: List<AttendanceSession>) {
        val bytes = JSONObject().put("sessions", JSONArray().apply { snapshot.forEach { put(toJson(it)) } })
            .toString().toByteArray()
        val stream = try {
            file.startWrite()
        } catch (e: Exception) {
            Log.e(TAG, "Could not save attendance", e)
            return
        }
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            Log.e(TAG, "Could not save attendance", e)
            file.failWrite(stream)
        }
    }

    private fun load(): List<AttendanceSession> {
        if (!file.baseFile.exists()) return emptyList()
        val bytes = try {
            file.readFully()
        } catch (e: Exception) {
            loadProblem = "The attendance records could not be read (${e.message})."
            return emptyList()
        }
        val array = try {
            JSONObject(String(bytes)).getJSONArray("sessions")
        } catch (e: Exception) {
            loadProblem = "The attendance records were damaged and could not be read." + keepCopyNote(bytes)
            return emptyList()
        }
        var skipped = 0
        val loaded = (0 until array.length()).mapNotNull { i ->
            try {
                fromJson(array.getJSONObject(i))
            } catch (e: Exception) {
                skipped++
                null
            }
        }
        if (skipped > 0) loadProblem = "$skipped damaged attendance records were skipped." + keepCopyNote(bytes)
        return loaded
    }

    private fun keepCopyNote(bytes: ByteArray): String = try {
        val name = "attendance.corrupt-${System.currentTimeMillis()}.json"
        File(dir, name).writeBytes(bytes)
        "\nThe original file was kept as $name."
    } catch (e: Exception) {
        ""
    }

    private fun toJson(s: AttendanceSession) = JSONObject()
        .put("id", s.id)
        .put("groups", JSONArray(s.groups))
        .put("startedAt", s.startedAtMs)
        .put("endedAt", s.endedAtMs ?: JSONObject.NULL)
        .put("roster", JSONArray().apply {
            s.roster.forEach { r ->
                put(JSONObject().put("id", r.studentId).put("name", r.name).put("group", r.group)
                    .put("year", r.year ?: JSONObject.NULL).put("staff", r.isStaff))
            }
        })
        .put("marks", JSONArray().apply {
            s.marks.forEach { (id, m) -> put(JSONObject().put("id", id).put("at", m.atMs).put("manual", m.manual)) }
        })

    private fun fromJson(o: JSONObject): AttendanceSession {
        val groups = o.getJSONArray("groups")
        val roster = o.getJSONArray("roster")
        val marks = o.getJSONArray("marks")
        return AttendanceSession(
            id = o.getString("id"),
            groups = List(groups.length()) { groups.getString(it) },
            startedAtMs = o.getLong("startedAt"),
            endedAtMs = if (o.isNull("endedAt")) null else o.getLong("endedAt"),
            roster = List(roster.length()) { i ->
                val r = roster.getJSONObject(i)
                RosterEntry(r.getString("id"), r.getString("name"), r.getString("group"),
                    if (r.isNull("year")) null else r.getInt("year"), r.optBoolean("staff", false))
            },
            marks = (0 until marks.length()).associate { i ->
                val m = marks.getJSONObject(i)
                m.getString("id") to Mark(m.getLong("at"), m.optBoolean("manual", false))
            },
        )
    }

    companion object {
        private const val TAG = "StudentLens"
        const val FILE_NAME = "attendance.json"
    }
}
