package com.jim.studentlens.students

import android.content.Context
import androidx.core.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Saves enrolled students in a JSON file in the app's private storage
 * (other apps cannot read it). Only names, group, year and templates are
 * stored – never face images.
 *
 * AtomicFile writes to a temporary file first and swaps it in at the end, so
 * a crash during saving cannot leave a half-written, corrupted file.
 *
 * File format:
 * { "students": [ { "id", "name", "group", "year", "source",
 *                   "templates": [ { "pose", "embedding": [128 numbers] } ] } ] }
 */
class StudentStore(context: Context) {

    private val file = AtomicFile(File(context.filesDir, "students.json"))

    var students: List<Student> = load()
        private set

    fun add(student: Student) {
        students = students + student
        save()
    }

    /** Replaces the student with the same id (e.g. after learning a template). Ignored if deleted meanwhile. */
    fun update(student: Student) {
        if (students.none { it.id == student.id }) return
        students = students.map { if (it.id == student.id) student else it }
        save()
    }

    fun delete(id: String) {
        students = students.filter { it.id != id }
        save()
    }

    private fun load(): List<Student> {
        if (!file.baseFile.exists()) return emptyList()
        val root = JSONObject(String(file.readFully()))
        val array = root.getJSONArray("students")
        return List(array.length()) { i -> studentFromJson(array.getJSONObject(i)) }
    }

    private fun save() {
        val array = JSONArray()
        students.forEach { array.put(studentToJson(it)) }
        val bytes = JSONObject().put("students", array).toString(2).toByteArray()

        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    private fun studentToJson(s: Student) = JSONObject()
        .put("id", s.id)
        .put("name", s.details.name)
        .put("group", s.details.group)
        .put("year", s.details.year)
        .put("source", s.source.name)
        .put("templates", JSONArray().apply {
            s.templates.forEach { t ->
                put(JSONObject()
                    .put("pose", t.pose)
                    .put("embedding", JSONArray().apply { t.embedding.forEach { put(it.toDouble()) } }))
            }
        })

    private fun studentFromJson(o: JSONObject): Student {
        val templates = o.getJSONArray("templates")
        return Student(
            id = o.getString("id"),
            details = StudentDetails(o.getString("name"), o.getString("group"), o.getInt("year")),
            // Students saved before "source" existed were enrolled with multi-capture
            source = EnrolmentSource.valueOf(o.optString("source", EnrolmentSource.MULTI_CAPTURE.name)),
            templates = List(templates.length()) { i ->
                val t = templates.getJSONObject(i)
                val numbers = t.getJSONArray("embedding")
                FaceTemplate(
                    embedding = FloatArray(numbers.length()) { j -> numbers.getDouble(j).toFloat() },
                    pose = t.getString("pose"),
                )
            },
        )
    }
}
