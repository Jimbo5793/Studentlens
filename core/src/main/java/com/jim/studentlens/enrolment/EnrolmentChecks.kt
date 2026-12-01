package com.jim.studentlens.enrolment

import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.recognition.FaceQuality
import com.jim.studentlens.recognition.FaceResult
import java.util.Locale
import kotlin.math.abs

/**
 * Quality checks shared by both enrolment modes. Each returns a message for
 * the user explaining what is wrong, or null if the check passes.
 */
class EnrolmentChecks(private val config: RecognitionConfig) {

    /** Exactly one face, optionally fully inside the picture, big enough, sharp enough. */
    fun imageProblem(frame: CameraFrame, faces: List<FaceResult>, requireInsideFrame: Boolean): String? {
        if (faces.isEmpty()) return "No face found"
        if (faces.size > 1) return "More than one face in the picture – only the student should be visible"

        val box = faces[0].box
        if (requireInsideFrame && FaceQuality.isClipped(frame, box)) return "Face is partly outside the picture"

        if (box.width() < config.minFaceSizePx) {
            return "Face too small – move closer or use a larger photo " +
                "(face is ${box.width()} px wide, need ${config.minFaceSizePx})"
        }

        val sharpness = FaceQuality.sharpness(frame, box)
        if (sharpness < config.minSharpness) {
            return "Too blurry (sharpness %.0f, need %.0f)".format(Locale.US, sharpness, config.minSharpness)
        }
        return null
    }

    /** Head turn and tilt both within ±enrolFrontalMaxDegrees. Skipped if no angles are available. */
    fun notFrontalProblem(face: FaceResult): String? {
        val yaw = face.yawDegrees ?: return null
        val pitch = face.pitchDegrees ?: return null
        val max = config.enrolFrontalMaxDegrees
        if (abs(yaw) > max || abs(pitch) > max) {
            return "Face must look roughly straight at the camera (turn %.0f°, tilt %.0f°, allowed ±%.0f°)"
                .format(Locale.US, yaw, pitch, max)
        }
        return null
    }
}
