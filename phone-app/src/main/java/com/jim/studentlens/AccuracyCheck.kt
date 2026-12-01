package com.jim.studentlens

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.jim.studentlens.accuracy.PhotoSetEvaluation
import com.jim.studentlens.accuracy.ScoreStats
import com.jim.studentlens.accuracy.TemplateReport
import com.jim.studentlens.recognition.OpenSourceMatcher
import com.jim.studentlens.recognition.RecognitionPipeline
import com.jim.studentlens.recognition.StudentRanker
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentStore
import java.io.File
import kotlin.concurrent.thread

/**
 * Measures recognition accuracy, so changes to the face model can be compared
 * before and after. Three measurements, each written to the diagnostics file
 * (marked "ACCURACY") and shown in a dialog:
 *
 *  A. Enrolled templates – the students on the phone, no camera (TemplateReport).
 *  B. Photo set – labelled photos in the app's folder, one sub-folder per person:
 *       /sdcard/Android/data/com.jim.studentlens/files/accuracy-photos/<name>/ (jpg or png photos)
 *     Every template recipe the app knows runs on the same photos (PhotoSetEvaluation).
 *  C. Live – point the camera at one enrolled student for [LIVE_SECONDS]; every
 *     template of the face at the crosshair is compared with that student and
 *     with everyone else.
 *
 * Also started over USB, to repeat a measurement exactly:
 *   adb shell am start -n com.jim.studentlens/.MainActivity --es accuracy_check templates   (or: photos)
 */
class AccuracyCheck(
    private val activity: Activity,
    private val store: StudentStore,
    private val pipeline: RecognitionPipeline,
    private val diagnostics: Diagnostics,
) {
    private val photoFolder = File(activity.getExternalFilesDir(null), PHOTO_FOLDER)
    private val main = Handler(Looper.getMainLooper())

    fun showMenu() {
        AlertDialog.Builder(activity)
            .setTitle("Accuracy check")
            .setItems(arrayOf(
                "Enrolled templates (no camera)",
                "Photo set (accuracy-photos folder)",
                "Live: look at one student for $LIVE_SECONDS s…",
            )) { _, which ->
                when (which) {
                    0 -> runTemplates()
                    1 -> runPhotoSet()
                    2 -> chooseLiveStudent()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    /** For the adb command (see the class comment). */
    fun runFromIntent(which: String?) {
        when (which) {
            "templates" -> runTemplates()
            "photos" -> runPhotoSet()
        }
    }

    // ---------- A. Enrolled templates ----------

    fun runTemplates() {
        val result = TemplateReport.measure(store.students, pipeline.modelId)
        report("Enrolled templates (model ${pipeline.modelId})", result.lines())
    }

    // ---------- B. Photo set ----------

    fun runPhotoSet() {
        val people = photoFolder.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }.map { dir ->
            val photos = dir.listFiles { f -> f.extension.lowercase() in PHOTO_TYPES }.orEmpty().sortedBy { it.name }
            PhotoSetEvaluation.Person(dir.name, photos.map { file -> { loadPhoto(file) } })
        }.filter { it.photos.size >= 2 }
        if (people.size < 2) {
            AlertDialog.Builder(activity)
                .setTitle("No photo set")
                .setMessage("Put photos in\n${photoFolder.absolutePath}\nwith one folder per person and at least two photos each.")
                .setPositiveButton("OK", null)
                .show()
            return
        }

        val progress = AlertDialog.Builder(activity).setTitle("Photo set").setMessage("Starting…").setCancelable(false).show()
        thread(name = "accuracy-check") {
            // Its own matcher, so the camera keeps running meanwhile
            val matcher = OpenSourceMatcher(activity)
            val lines = try {
                val evaluation = PhotoSetEvaluation({ matcher.detectFaces(it, photo = true) }, matcher.recipes(), RecognitionConfig())
                evaluation.run(people) { done, total ->
                    if (done % 10 == 0) main.post { progress.setMessage("Photo $done of $total…") }
                }.lines()
            } catch (e: Exception) {
                listOf("failed: $e")
            } finally {
                matcher.close()
            }
            main.post {
                progress.dismiss()
                report("Photo set", lines)
            }
        }
    }

    private fun loadPhoto(file: File): Bitmap? =
        BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 })

    // ---------- C. Live ----------

    private fun chooseLiveStudent() {
        val students = store.students.sortedBy { it.details.name.lowercase() }
        if (students.isEmpty()) return toast("No students enrolled yet")
        AlertDialog.Builder(activity)
            .setTitle("Who will be in front of the camera?")
            .setItems(students.map { "${it.details.name} (${it.details.group})" }.toTypedArray()) { _, i -> runLive(students[i]) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun runLive(target: Student) {
        val same = mutableListOf<Float>()
        val nearestOther = mutableListOf<Float>()
        val nearestNames = mutableMapOf<String, Int>()
        val modelId = pipeline.modelId
        toast("Point the crosshair at ${target.details.name} for $LIVE_SECONDS seconds")

        pipeline.onPrimaryTemplate = { template ->
            val ranked = StudentRanker.rank(template, store.students, modelId)
            val mine = ranked.firstOrNull { it.student.id == target.id }
            val other = ranked.firstOrNull { it.student.id != target.id }
            synchronized(same) {
                if (mine != null) same += mine.score
                if (other != null) {
                    nearestOther += other.score
                    nearestNames.merge(other.student.details.name, 1, Int::plus)
                }
            }
        }
        main.postDelayed({
            pipeline.onPrimaryTemplate = null
            val lines = synchronized(same) {
                val margins = same.zip(nearestOther) { s, o -> s - o }
                listOf(
                    "live: ${target.details.name}, ${same.size} templates in $LIVE_SECONDS s",
                    "  same person (vs own enrolment): ${ScoreStats(same)}",
                    "  nearest other person: ${ScoreStats(nearestOther)} " +
                        "(mostly ${nearestNames.maxByOrNull { it.value }?.key ?: "-"})",
                    "  margin (own - nearest other): ${ScoreStats(margins)}",
                )
            }
            report("Live check", lines)
        }, LIVE_SECONDS * 1000L)
    }

    // ---------- Output ----------

    private fun report(title: String, lines: List<String>) {
        diagnostics.log("ACCURACY ===== $title =====")
        lines.forEach { diagnostics.log("ACCURACY $it") }
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(lines.joinToString("\n"))
            .setPositiveButton("OK", null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    companion object {
        const val PHOTO_FOLDER = "accuracy-photos"
        const val INTENT_EXTRA = "accuracy_check"
        private const val LIVE_SECONDS = 10
        private val PHOTO_TYPES = setOf("jpg", "jpeg", "png")
    }
}
