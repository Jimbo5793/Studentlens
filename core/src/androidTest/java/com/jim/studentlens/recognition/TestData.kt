package com.jim.studentlens.recognition

import android.graphics.Rect
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.FaceTemplate
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentDetails
import kotlin.math.sqrt

/** Small builders shared by the tests. */
object TestData {

    const val SIZE = 128

    /** The model id test templates are made with (the running model's). */
    const val MODEL = MobileFaceNetEmbedder.MODEL_ID

    /**
     * A template made of [weights] on the first axes, normalised to length 1.
     * axis(0) and axis(1) have similarity 0; vector(0.8f, 0.6f) has similarity 0.8 with axis(0).
     */
    fun vector(vararg weights: Float): FloatArray {
        val v = FloatArray(SIZE)
        weights.forEachIndexed { i, w -> v[i] = w }
        val length = sqrt(v.fold(0f) { s, x -> s + x * x })
        for (i in v.indices) v[i] /= length
        return v
    }

    fun axis(i: Int): FloatArray = FloatArray(SIZE).also { it[i] = 1f }

    fun student(id: String, name: String = id, vararg templates: FloatArray, pose: String = "PHOTO", model: String = MODEL) = Student(
        id = id,
        details = StudentDetails(name, "IT-21", 2),
        source = EnrolmentSource.GALLERY_PHOTO,
        templates = templates.map { FaceTemplate(it, pose, model) },
    )

    fun face(left: Int, top: Int, right: Int, bottom: Int, trackingId: Int? = null) =
        FaceResult(Rect(left, top, right, bottom), yawDegrees = 0f, pitchDegrees = 0f, rollDegrees = 0f, trackingId = trackingId)
}
