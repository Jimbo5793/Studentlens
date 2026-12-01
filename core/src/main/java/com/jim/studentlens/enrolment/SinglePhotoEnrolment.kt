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
 * One template is stored. (Version 0.1 also stored the photo's mirror image as
 * a second template; the model gives a mirrored face the same template, so that
 * only duplicated it – see MobileFaceNetEmbedder.)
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

        templates = listOf(FaceTemplate(makeTemplate(frame, faces[0]), "PHOTO", makeTemplate.modelId))
        return CaptureOutcome.Accepted("Photo accepted")
    }
}
