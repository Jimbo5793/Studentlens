package com.jim.studentlens.enrolment

import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.recognition.FaceResult
import com.jim.studentlens.recognition.cosineSimilarity
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.FaceTemplate
import com.jim.studentlens.students.StudentDetails
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sign

/**
 * Optional enrolment mode (switched on in Settings): walks through the
 * [PoseStep]s with the camera and keeps one template per step. Kept so that
 * single-photo and multi-capture enrolment can be compared for accuracy.
 *
 * Every capture is checked, in this order:
 *  1. exactly one face, fully inside the picture, big enough, sharp
 *  2. head angle matches the current step
 *  3. looks like the same person as capture 1
 */
class MultiCaptureEnrolment(
    override val details: StudentDetails,
    private val config: RecognitionConfig,
) : Enrolment {

    override val source = EnrolmentSource.MULTI_CAPTURE
    private val checks = EnrolmentChecks(config)
    private val captured = mutableListOf<FaceTemplate>()
    private var firstTurnYaw: Float? = null

    override val templates: List<FaceTemplate> get() = captured
    override val isComplete: Boolean get() = currentStep == null
    val maxCaptures: Int get() = PoseStep.entries.size
    val currentStep: PoseStep? get() = PoseStep.entries.getOrNull(captured.size)
    val canFinish: Boolean get() = captured.size >= config.minCaptures

    override fun tryCapture(frame: CameraFrame, faces: List<FaceResult>, makeTemplate: TemplateMaker): CaptureOutcome {
        val step = currentStep ?: return CaptureOutcome.Rejected("All captures are done")

        val problem = checks.imageProblem(frame, faces, requireInsideFrame = true)
            ?: checkPose(step, faces[0])
        if (problem != null) return CaptureOutcome.Rejected(problem)

        val embedding = makeTemplate(frame, faces[0])
        captured.firstOrNull()?.let { first ->
            val similarity = cosineSimilarity(first.embedding, embedding)
            if (similarity < config.sameStudentMinSimilarity) {
                return CaptureOutcome.Rejected(
                    "Doesn't look like the same person as capture 1 (similarity %.2f)".format(Locale.US, similarity)
                )
            }
        }

        if (step == PoseStep.TURN_ONE_SIDE) firstTurnYaw = faces[0].yawDegrees
        captured += FaceTemplate(embedding, step.name, makeTemplate.modelId)
        return CaptureOutcome.Accepted("Captured: ${step.instruction.lowercase()}")
    }

    /** Returns a message if the head angle is wrong for [step]. Skipped if no angles are available. */
    private fun checkPose(step: PoseStep, face: FaceResult): String? {
        val yaw = face.yawDegrees ?: return null
        val pitch = face.pitchDegrees ?: return null
        val angles = "(turn %.0f°, tilt %.0f°)".format(Locale.US, yaw, pitch)

        return when (step) {
            PoseStep.STRAIGHT -> checks.notFrontalProblem(face)

            PoseStep.TURN_ONE_SIDE -> checkTurn(yaw, angles)

            PoseStep.TURN_OTHER_SIDE -> checkTurn(yaw, angles)
                ?: firstTurnYaw?.let { first ->
                    if (sign(yaw) == sign(first)) "That's the same side as before – turn the other way $angles" else null
                }

            PoseStep.CHIN_UP -> checkTilt(pitch, angles, "up")
            PoseStep.CHIN_DOWN -> checkTilt(-pitch, angles, "down")
        }
    }

    private fun checkTurn(yaw: Float, angles: String): String? = when {
        abs(yaw) < config.turnMinDegrees -> "Turn your head a little more $angles"
        abs(yaw) > config.turnMaxDegrees -> "Turned too far – turn back a little $angles"
        else -> null
    }

    /** [tilt] is positive in the requested direction. */
    private fun checkTilt(tilt: Float, angles: String, direction: String): String? = when {
        tilt < config.tiltMinDegrees -> "Tilt your chin a little more $direction $angles"
        tilt > config.tiltMaxDegrees -> "Tilted too far – a little less $angles"
        else -> null
    }
}
