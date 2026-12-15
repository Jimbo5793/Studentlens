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

/**
 * When someone was marked present, and how: in the live view (strict rule),
 * in snapshot number [snapshot], by hand, by hand after the teacher confirmed
 * an uncertain match ([reviewed]), or by ring focus ([focused]: the teacher
 * pointed at them and they were recognised).
 */
data class Mark(
    val atMs: Long,
    val manual: Boolean,
    val reviewed: Boolean = false,
    val snapshot: Int? = null,
    val focused: Boolean = false,
)

/** One room photo taken during attendance: what it found (numbers only). */
data class SnapshotRecord(
    val number: Int,
    val atMs: Long,
    val faces: Int,
    /** Expected people recognised confidently in this photo (present already or not). */
    val recognised: Int,
    /** People marked present by this photo (not seen before). */
    val newlyPresent: Int,
    val uncertain: Int,
    /** Faces not recognised, by reason (FaceIssue name -> count). */
    val issues: Map<String, Int>,
)

/**
 * An expected student a face looked like, without meeting the strict attendance
 * rule. Never marks anyone; the teacher confirms or dismisses it.
 */
data class Review(
    /** Checks on which this student was a face's best match (score >= reviewMinScore). */
    val checks: Int,
    val bestScore: Float,
    /** Name of someone the face was nearly as similar to, at the best check. */
    val lookAlike: String?,
    val lastAtMs: Long,
    /** The teacher said "not present". */
    val dismissed: Boolean = false,
    /** Came from a snapshot: one uncertain match in a still photo is enough to ask the teacher. */
    val fromSnapshot: Boolean = false,
)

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
    /** Uncertain matches by student id (see Review). */
    val reviews: Map<String, Review> = emptyMap(),
    /** Room photos taken while attendance was on, oldest first. */
    val snapshots: List<SnapshotRecord> = emptyList(),
    /** In how many snapshots each student was confidently recognised. */
    val sightings: Map<String, Int> = emptyMap(),
) {
    val isActive: Boolean get() = endedAtMs == null
    val presentCount: Int get() = roster.count { it.studentId in marks }

    /** Expected people not (yet) marked present: the "not found" list. */
    val notFound: List<RosterEntry> get() = roster.filter { it.studentId !in marks }

    /** Expected people still waiting for the teacher's decision: not present, not dismissed, seen on at least [minChecks] checks. */
    fun toReview(minChecks: Int): List<Pair<RosterEntry, Review>> = roster.mapNotNull { r ->
        val review = reviews[r.studentId] ?: return@mapNotNull null
        if (r.studentId in marks || review.dismissed || (review.checks < minChecks && !review.fromSnapshot)) null else r to review
    }.sortedByDescending { it.second.bestScore }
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
 *
 * [reviewMinChecks]: how often a student must be noted as uncertain before they
 * appear on the review list (RecognitionConfig.reviewMinChecks).
 */
class AttendanceStore(private val dir: File, val reviewMinChecks: Int = 3) {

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

    /**
     * Notes an uncertain match of [studentId] in the open list (see Review). Returns
     * true when this put them on the review list just now. Ignored for people
     * not expected, already present, or dismissed by the teacher.
     */
    @Synchronized
    fun noteUncertain(studentId: String, score: Float, lookAlike: String?, nowMs: Long): Boolean {
        val current = active ?: return false
        if (studentId in current.marks || current.roster.none { it.studentId == studentId }) return false
        val old = current.reviews[studentId]
        if (old?.dismissed == true) return false
        val better = old == null || score > old.bestScore
        val review = Review(
            checks = (old?.checks ?: 0) + 1,
            bestScore = if (better) score else old!!.bestScore,
            lookAlike = if (better) lookAlike else old!!.lookAlike,
            lastAtMs = nowMs,
        )
        val updated = current.copy(reviews = current.reviews + (studentId to review))
        sessions = sessions.map { if (it.id == updated.id) updated else it }
        // Notes come every frame: only write when the list or a best score visibly changes
        val becameReviewable = review.checks == reviewMinChecks
        if (becameReviewable || (review.checks > reviewMinChecks && review.bestScore >= (old?.bestScore ?: 0f) + 0.01f)) scheduleSave()
        return becameReviewable
    }

    /**
     * Records a snapshot in the open list: [confident] people are marked present
     * (if not already) and their sighting counted; [uncertain] people
     * (id, score, look-alike) go to the review list. Returns the record, or null
     * if no list is open.
     */
    @Synchronized
    fun addSnapshot(
        nowMs: Long,
        faces: Int,
        confident: List<String>,
        uncertain: List<Triple<String, Float, String?>>,
        issues: Map<String, Int>,
    ): SnapshotRecord? {
        val current = active ?: return null
        val expected = current.roster.mapTo(HashSet()) { it.studentId }
        val number = current.snapshots.size + 1
        val seen = confident.filter { it in expected }
        val newly = seen.filter { it !in current.marks }
        var reviews = current.reviews
        var uncertainCount = 0
        for ((id, score, lookAlike) in uncertain) {
            if (id !in expected || id in current.marks) continue
            val old = reviews[id]
            if (old?.dismissed == true) continue
            uncertainCount++
            val better = old == null || score > old.bestScore
            reviews = reviews + (id to Review(
                checks = (old?.checks ?: 0) + 1,
                bestScore = if (better) score else old!!.bestScore,
                lookAlike = if (better) lookAlike else old!!.lookAlike,
                lastAtMs = nowMs,
                fromSnapshot = true,
            ))
        }
        val record = SnapshotRecord(number, nowMs, faces, seen.size, newly.size, uncertainCount, issues)
        replace(current.copy(
            marks = current.marks + newly.associateWith { Mark(nowMs, manual = false, snapshot = number) },
            reviews = reviews,
            snapshots = current.snapshots + record,
            sightings = current.sightings + seen.associateWith { (current.sightings[it] ?: 0) + 1 },
        ))
        return record
    }

    /**
     * Ring focus recognised [studentId]: marked present (method "Focus"). Returns
     * true when they are present (also if they already were), false when no list
     * is open or they are not expected.
     */
    @Synchronized
    fun markFocused(studentId: String, nowMs: Long): Boolean {
        val current = active ?: return false
        if (studentId in current.marks) return true
        if (current.roster.none { it.studentId == studentId }) return false
        replace(current.copy(marks = current.marks + (studentId to Mark(nowMs, manual = false, focused = true))))
        return true
    }

    /**
     * A single uncertain match the teacher deliberately looked at (ring focus):
     * straight onto the review list, like an uncertain snapshot match.
     */
    @Synchronized
    fun addForReview(studentId: String, score: Float, lookAlike: String?, nowMs: Long): Boolean {
        val current = active ?: return false
        if (studentId in current.marks || current.roster.none { it.studentId == studentId }) return false
        val old = current.reviews[studentId]
        if (old?.dismissed == true) return false
        val better = old == null || score > old.bestScore
        replace(current.copy(reviews = current.reviews + (studentId to Review(
            checks = (old?.checks ?: 0) + 1,
            bestScore = if (better) score else old!!.bestScore,
            lookAlike = if (better) lookAlike else old!!.lookAlike,
            lastAtMs = nowMs,
            fromSnapshot = true,
        ))))
        return true
    }

    /** The teacher confirmed an uncertain match: marked present by hand, noted as reviewed. */
    @Synchronized
    fun confirmReview(sessionId: String, studentId: String, nowMs: Long) {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        if (session.roster.none { it.studentId == studentId } || studentId in session.marks) return
        replace(session.copy(marks = session.marks + (studentId to Mark(nowMs, manual = true, reviewed = true))))
    }

    /** The teacher said the uncertain match was not this student: removed from the review list for good. */
    @Synchronized
    fun dismissReview(sessionId: String, studentId: String) {
        val session = sessions.firstOrNull { it.id == sessionId } ?: return
        val review = session.reviews[studentId] ?: return
        replace(session.copy(reviews = session.reviews + (studentId to review.copy(dismissed = true))))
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
            s.marks.forEach { (id, m) ->
                put(JSONObject().put("id", id).put("at", m.atMs).put("manual", m.manual).put("reviewed", m.reviewed)
                    .put("snapshot", m.snapshot ?: JSONObject.NULL).put("focused", m.focused))
            }
        })
        .put("reviews", JSONArray().apply {
            s.reviews.forEach { (id, r) ->
                put(JSONObject().put("id", id).put("checks", r.checks).put("best", r.bestScore.toDouble())
                    .put("lookAlike", r.lookAlike ?: JSONObject.NULL).put("last", r.lastAtMs).put("dismissed", r.dismissed)
                    .put("fromSnapshot", r.fromSnapshot))
            }
        })
        .put("snapshots", JSONArray().apply {
            s.snapshots.forEach { r ->
                put(JSONObject().put("n", r.number).put("at", r.atMs).put("faces", r.faces).put("recognised", r.recognised)
                    .put("new", r.newlyPresent).put("uncertain", r.uncertain).put("issues", JSONObject(r.issues as Map<*, *>)))
            }
        })
        .put("sightings", JSONObject(s.sightings as Map<*, *>))

    private fun fromJson(o: JSONObject): AttendanceSession {
        val groups = o.getJSONArray("groups")
        val roster = o.getJSONArray("roster")
        val marks = o.getJSONArray("marks")
        val reviews = o.optJSONArray("reviews") ?: JSONArray() // lists from before the review list have none
        val snapshots = o.optJSONArray("snapshots") ?: JSONArray()
        val sightings = o.optJSONObject("sightings") ?: JSONObject()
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
                m.getString("id") to Mark(m.getLong("at"), m.optBoolean("manual", false), m.optBoolean("reviewed", false),
                    if (m.isNull("snapshot")) null else m.getInt("snapshot"), m.optBoolean("focused", false))
            },
            reviews = (0 until reviews.length()).associate { i ->
                val r = reviews.getJSONObject(i)
                r.getString("id") to Review(
                    checks = r.getInt("checks"),
                    bestScore = r.getDouble("best").toFloat(),
                    lookAlike = if (r.isNull("lookAlike")) null else r.getString("lookAlike"),
                    lastAtMs = r.getLong("last"),
                    dismissed = r.optBoolean("dismissed", false),
                    fromSnapshot = r.optBoolean("fromSnapshot", false),
                )
            },
            snapshots = (0 until snapshots.length()).map { i ->
                val r = snapshots.getJSONObject(i)
                val issues = r.optJSONObject("issues") ?: JSONObject()
                SnapshotRecord(r.getInt("n"), r.getLong("at"), r.getInt("faces"), r.getInt("recognised"), r.getInt("new"),
                    r.getInt("uncertain"), issues.keys().asSequence().associateWith { issues.getInt(it) })
            },
            sightings = sightings.keys().asSequence().associateWith { sightings.getInt(it) },
        )
    }

    companion object {
        private const val TAG = "StudentLens"
        const val FILE_NAME = "attendance.json"
    }
}
