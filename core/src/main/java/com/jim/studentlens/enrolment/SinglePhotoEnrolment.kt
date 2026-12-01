package com.jim.studentlens.enrolment

import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.recognition.FaceResult
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.FaceTemplate
import com.jim.studentlens.students.StudentDetails

/**
 * Enrolment from ONE image – as in production, where only the university ID
 * photo exists. The image comes from the gallery or from one camera capture.
 *
 * Checks: one face, big enough, sharp, roughly frontal. Not required: face
 * fully inside the image, because ID photos are often cropped tightly.
 *
 * Two templates are stored: the photo and its left-right mirror image. The
 * mirror acts as a second, slightly different view of the face, which helps
 * when the student is seen turned a little to the other side.
 */
class SinglePhotoEnrolment(
    override val details: StudentDetails,
    override val source: EnrolmentSource,
    config: RecognitionConfig,
) : Enrolment {

    private val checks = EnrolmentChecks(config)
    override var templates: List<FaceTemplate> = emptyList()
        private set
    override val isComplete: Boolean get() = templates.isNotEmpty()

    override fun tryCapture(frame: CameraFrame, faces: List<FaceResult>, makeTemplate: TemplateMaker): CaptureOutcome {
        if (isComplete) return CaptureOutcome.Rejected("Photo already taken")

        val problem = checks.imageProblem(frame, faces, requireInsideFrame = false)
            ?: checks.notFrontalProblem(faces[0])
        if (problem != null) return CaptureOutcome.Rejected(problem)

        val face = faces[0]
        val original = makeTemplate(frame, face)
        val mirrored = makeTemplate(frame.mirrored(), face.mirrored(frame.width))
        templates = listOf(
            FaceTemplate(original, "PHOTO", makeTemplate.modelId),
            FaceTemplate(mirrored, "PHOTO_MIRRORED", makeTemplate.modelId),
        )
        return CaptureOutcome.Accepted("Photo accepted")
    }
}
