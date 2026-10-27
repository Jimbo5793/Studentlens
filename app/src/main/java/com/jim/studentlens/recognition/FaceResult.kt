package com.jim.studentlens.recognition

import android.graphics.Rect

/**
 * One face found in a frame. [box] is in frame pixel coordinates.
 *
 * Head angles in degrees, null if the matcher cannot provide them:
 *  - [yawDegrees]:   turning left/right (0 = facing the camera)
 *  - [pitchDegrees]: tilting up/down, positive = chin up
 */
data class FaceResult(
    val box: Rect,
    val yawDegrees: Float? = null,
    val pitchDegrees: Float? = null,
) {
    /** Where this face is in the left-right flipped frame (see CameraFrame.mirrored). */
    fun mirrored(frameWidth: Int) = FaceResult(
        box = Rect(frameWidth - box.right, box.top, frameWidth - box.left, box.bottom),
        yawDegrees = yawDegrees?.let { -it },
        pitchDegrees = pitchDegrees,
    )
}
