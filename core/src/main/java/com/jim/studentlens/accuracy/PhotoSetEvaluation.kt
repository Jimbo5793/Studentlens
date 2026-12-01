package com.jim.studentlens.accuracy

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.recognition.FaceResult
import com.jim.studentlens.recognition.FaceSelector
import java.util.Locale

/** One way of turning a face into a template, so different ways can be compared on the same photos. */
class TemplateRecipe(val name: String, val make: (CameraFrame, FaceResult) -> FloatArray)

/**
 * Accuracy measurement B: runs a folder of labelled photos (several per person)
 * through each [TemplateRecipe] and scores the result with [PhotoSetScores].
 * Every recipe sees exactly the same photos and the same detected faces, so the
 * numbers can be compared fairly – which is the point of measuring "before and after".
 *
 * Each photo is placed in a 640x480 frame (the size live frames are detected at),
 * and the face closest to the centre is used, like the crosshair in the app.
 */
class PhotoSetEvaluation(
    private val detect: (CameraFrame) -> List<FaceResult>,
    private val recipes: List<TemplateRecipe>,
    private val config: RecognitionConfig,
) {
    /** A person's photos; each loader returns null when the file can't be read. */
    class Person(val name: String, val photos: List<() -> Bitmap?>)

    class Report(
        val people: Int,
        val photosUsed: Int,
        val photosWithoutFace: Int,
        /** Faces without all five landmarks; aligned recipes fall back to the square crop for them. */
        val facesWithoutLandmarks: Int,
        val detectionMs: Float,
        /** Per recipe: scores with the enrolment photo alone, and with its mirror image added. */
        val results: Map<String, Pair<PhotoSetScores.Result, PhotoSetScores.Result>>,
    ) {
        fun lines(): List<String> = buildList {
            add(String.format(Locale.US, "photo set: %d people, %d photos used, %d without a face, %d without landmarks, detection avg %.1f ms",
                people, photosUsed, photosWithoutFace, facesWithoutLandmarks, detectionMs))
            for ((recipe, scores) in results) {
                add("recipe $recipe, enrolment photo only:")
                addAll(scores.first.lines())
                add("recipe $recipe, enrolment photo + mirror image:")
                addAll(scores.second.lines().filter { "recognised" in it || "own enrolment" in it })
            }
        }
    }

    /** Blocking; run on a background thread. [onProgress] gets (photos done, photos in total). */
    fun run(people: List<Person>, onProgress: (Int, Int) -> Unit = { _, _ -> }): Report {
        val total = people.sumOf { it.photos.size }
        val templates = recipes.associate { it.name to mutableMapOf<String, MutableList<PhotoTemplates>>() }
        var done = 0
        var used = 0
        var withoutFace = 0
        var withoutLandmarks = 0
        var detectionMs = 0L

        for (person in people) {
            for (load in person.photos) {
                onProgress(done++, total)
                val photo = load() ?: continue
                val frame = CameraFrame(toFrame(photo), 0)
                photo.recycle()
                val start = SystemClock.elapsedRealtime()
                val faces = detect(frame)
                detectionMs += SystemClock.elapsedRealtime() - start
                val face = FaceSelector.pickPrimary(faces, frame.width, frame.height, config)
                if (face == null) {
                    withoutFace++
                    continue
                }
                used++
                if (face.landmarks == null) withoutLandmarks++
                // Only a person's first usable photo is their enrolment, so only it needs the mirror template
                val isEnrolment = templates.values.first()[person.name].isNullOrEmpty()
                for (recipe in recipes) {
                    val mirror = if (isEnrolment) recipe.make(frame.mirrored(), face.mirrored(frame.width)) else null
                    templates.getValue(recipe.name).getOrPut(person.name) { mutableListOf() } +=
                        PhotoTemplates(recipe.make(frame, face), mirror)
                }
            }
        }
        onProgress(total, total)

        // People need at least two usable photos: one to enrol, one to look up
        val thresholds = listOf(config.matchThreshold, config.classMatchThreshold)
        val results = templates.mapValues { (_, byPerson) ->
            val usable = byPerson.filterValues { it.size >= 2 }
            PhotoSetScores.score(usable, useMirror = false, thresholds, config.minMargin) to
                PhotoSetScores.score(usable, useMirror = true, thresholds, config.minMargin)
        }
        val attempts = used + withoutFace
        return Report(people.size, used, withoutFace, withoutLandmarks, if (attempts > 0) detectionMs.toFloat() / attempts else 0f, results)
    }

    /** Scales the photo to fill the height of a 640x480 frame, centred, like a live camera frame. */
    private fun toFrame(photo: Bitmap): Bitmap {
        val frame = Bitmap.createBitmap(FRAME_WIDTH, FRAME_HEIGHT, Bitmap.Config.ARGB_8888)
        val scale = FRAME_HEIGHT.toFloat() / photo.height
        val w = photo.width * scale
        val left = (FRAME_WIDTH - w) / 2f
        Canvas(frame).apply {
            drawColor(Color.BLACK)
            drawBitmap(photo, null, RectF(left, 0f, left + w, FRAME_HEIGHT.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return frame
    }

    private companion object {
        const val FRAME_WIDTH = 640
        const val FRAME_HEIGHT = 480
    }
}
