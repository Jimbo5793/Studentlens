package com.jim.studentlens.students

import android.content.Context
import android.util.Log
import androidx.core.util.AtomicFile
import com.jim.studentlens.recognition.MobileFaceNetEmbedder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves enrolled students in a JSON file in the app's private storage
 * (other apps cannot read it). Only names, group, year/staff and templates are
 * stored – never face images.
 *
 * AtomicFile writes to a temporary file first and swaps it in at the end, so
 * a crash during saving cannot leave a half-written, corrupted file.
 *
 * A damaged file never stops the app from starting: whatever can be read is
 * kept, unreadable students or templates are skipped, the original file is
 * copied aside (students.corrupt-<time>.json) so nothing is lost for good, and
 * [loadProblem] says what happened so the app can tell the user.
 *
 * File format:
 * { "students": [ { "id", "name", "group", "year" (null for staff), "staff", "source",
 *                   "templates": [ { "pose", "model", "embedding": [128 numbers] } ] } ] }
 * Templates saved before "model" existed get MobileFaceNetEmbedder.LEGACY_MODEL_ID.
 */
class StudentStore(private val dir: File) {

    constructor(context: Context) : this(context.filesDir)

    private val file = AtomicFile(File(dir, FILE_NAME))

    /** Set when the file could not be read completely; null when all is well. */
    var loadProblem: String? = null
        private set

    var students: List<Student> = load()
        private set

    /**
     * Each change is kept in memory even if writing the file fails, so the
     * running app keeps working. Returns false when the file could not be written.
     */
    fun add(student: Student): Boolean {
        students = students + student
        return save()
    }

    /** Replaces the student with the same id (e.g. after learning a template). Ignored if deleted meanwhile. */
    fun update(student: Student): Boolean {
        if (students.none { it.id == student.id }) return true
        students = students.map { if (it.id == student.id) student else it }
        return save()
    }

    fun delete(id: String): Boolean {
        students = students.filter { it.id != id }
        return save()
    }

    /**
     * An enrolled student whose name matches [name], ignoring upper/lower case
     * and extra spaces – or null. Used to stop the same student being enrolled twice.
     */
    fun findByName(name: String): Student? {
        val wanted = normaliseName(name)
        return students.firstOrNull { normaliseName(it.details.name) == wanted }
    }

    private fun load(): List<Student> {
        if (!file.baseFile.exists()) return emptyList()

        val bytes = try {
            file.readFully()
        } catch (e: Exception) {
            Log.e(TAG, "Could not read $FILE_NAME", e)
            loadProblem = "The student list could not be read (${e.message}). Starting with an empty list."
            return emptyList()
        }

        val array = try {
            JSONObject(String(bytes)).getJSONArray("students")
        } catch (e: Exception) {
            Log.e(TAG, "$FILE_NAME is damaged", e)
            val copy = keepCopy(bytes)
            loadProblem = "The student list was damaged and could not be read. Starting with an empty list." +
                (copy?.let { "\nThe damaged file was kept as $it." } ?: "")
            return emptyList()
        }

        var skippedStudents = 0
        var skippedTemplates = 0
        val loaded = (0 until array.length()).mapNotNull { i ->
            try {
                val (student, skipped) = studentFromJson(array.getJSONObject(i))
                skippedTemplates += skipped
                student
            } catch (e: Exception) {
                Log.e(TAG, "Skipping unreadable student #$i", e)
                skippedStudents++
                null
            }
        }

        if (skippedStudents > 0 || skippedTemplates > 0) {
            val copy = keepCopy(bytes)
            loadProblem = buildString {
                append("Part of the student list was damaged. ${loaded.size} students were loaded")
                if (skippedStudents > 0) append(", $skippedStudents could not be read")
                if (skippedTemplates > 0) append(", $skippedTemplates damaged face templates were skipped")
                append(".")
                copy?.let { append("\nThe original file was kept as $it.") }
            }
        }
        return loaded
    }

    /** Copies the unreadable file aside before it can be overwritten. Returns the copy's name. */
    private fun keepCopy(bytes: ByteArray): String? = try {
        val name = "students.corrupt-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.json"
        File(dir, name).writeBytes(bytes)
        name
    } catch (e: Exception) {
        Log.e(TAG, "Could not keep a copy of the damaged file", e)
        null
    }

    private fun save(): Boolean {
        val array = JSONArray()
        students.forEach { array.put(studentToJson(it)) }
        val bytes = JSONObject().put("students", array).toString(2).toByteArray()

        val stream = try {
            file.startWrite()
        } catch (e: Exception) {
            Log.e(TAG, "Could not save students", e)
            return false
        }
        return try {
            stream.write(bytes)
            file.finishWrite(stream)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Could not save students", e)
            file.failWrite(stream)
            false
        }
    }

    private fun studentToJson(s: Student) = JSONObject()
        .put("id", s.id)
        .put("name", s.details.name)
        .put("group", s.details.group)
        .put("year", s.details.year ?: JSONObject.NULL)
        .put("staff", s.details.isStaff)
        .put("source", s.source.name)
        .put("templates", JSONArray().apply {
            s.templates.forEach { t ->
                put(JSONObject()
                    .put("pose", t.pose)
                    .put("model", t.model)
                    .put("embedding", JSONArray().apply { t.embedding.forEach { put(it.toDouble()) } }))
            }
        })

    /**
     * Reads one student; throws if the student itself is unreadable. Damaged
     * templates (wrong length, not numbers) are left out – one would otherwise
     * break matching for every frame. Returns the student and how many were left out.
     */
    private fun studentFromJson(o: JSONObject): Pair<Student, Int> {
        val templates = o.getJSONArray("templates")
        val kept = mutableListOf<FaceTemplate>()
        for (i in 0 until templates.length()) {
            val template = try {
                val t = templates.getJSONObject(i)
                val numbers = t.getJSONArray("embedding")
                val embedding = FloatArray(numbers.length()) { j -> numbers.getDouble(j).toFloat() }
                FaceTemplate(embedding, t.getString("pose"), t.optString("model", MobileFaceNetEmbedder.LEGACY_MODEL_ID))
                    .takeIf { embedding.size == MobileFaceNetEmbedder.EMBEDDING_SIZE && embedding.all { it.isFinite() } }
            } catch (e: Exception) {
                null
            }
            if (template != null) kept += template
        }
        val name = o.getString("name")
        require(name.isNotBlank()) { "student without a name" }
        // Students saved before "staff" existed are students
        val staff = o.optBoolean("staff", false)
        val year = if (o.isNull("year")) null else o.getInt("year")
        require(staff || year != null) { "student without a year" }
        val student = Student(
            id = o.getString("id"),
            details = StudentDetails(name, o.getString("group"), if (staff) null else year, staff),
            // Students saved before "source" existed were enrolled with multi-capture
            source = EnrolmentSource.entries.find { it.name == o.optString("source") } ?: EnrolmentSource.MULTI_CAPTURE,
            templates = kept,
        )
        return student to (templates.length() - kept.size)
    }

    companion object {
        private const val TAG = "StudentLens"
        const val FILE_NAME = "students.json"

        /** "  jim  O'Brien " -> "jim o'brien": for comparing names typed by hand. */
        fun normaliseName(name: String): String = name.trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    }
}
