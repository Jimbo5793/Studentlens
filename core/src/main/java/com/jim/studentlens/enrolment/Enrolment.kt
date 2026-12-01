package com.jim.studentlens.enrolment

import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.recognition.FaceResult
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.FaceTemplate
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentDetails
import java.util.UUID

/**
 * Turns a face into a template; provided by the pipeline (backed by the FaceMatcher).
 * [modelId] is stored with every template it makes (FaceTemplate.model).
 */
class TemplateMaker(val modelId: String, private val make: (CameraFrame, FaceResult) -> FloatArray) {
    operator fun invoke(frame: CameraFrame, face: FaceResult): FloatArray = make(frame, face)
}

/**
 * One enrolment in progress. Two kinds:
 *  - [SinglePhotoEnrolment]  – one image (gallery or camera); the default
 *  - [MultiCaptureEnrolment] – 3–5 guided poses; optional, for comparison
 * Independent of which camera, matcher or display is used.
 */
interface Enrolment {
    val details: StudentDetails
    val source: EnrolmentSource
    val templates: List<FaceTemplate>
    val isComplete: Boolean

    /** Checks one image; if it is good enough, its template(s) are kept. */
    fun tryCapture(frame: CameraFrame, faces: List<FaceResult>, makeTemplate: TemplateMaker): CaptureOutcome

    fun toStudent() = Student(
        id = UUID.randomUUID().toString(),
        details = details,
        source = source,
        templates = templates.toList(),
    )
}
