package com.jim.studentlens.recognition

import android.graphics.Rect

/**
 * One face found in a frame. [box] is in frame pixel coordinates.
 *
 * Head angles in degrees, null if the matcher cannot provide them:
 *  - [yawDegrees]:   turning left/right (0 = facing the camera)
 *  - [pitchDegrees]: tilting up/down, positive = chin up
 *  - [rollDegrees]:  tilting the head sideways, positive = counter-clockwise in the image
 *
 * [trackingId] stays the same for the same face across consecutive frames
 * (null if the matcher does not track faces).
 *
 * [landmarks]: eyes, nose and mouth corners in frame pixels, used to align the
 * face (null if the detector didn't find all five).
 */
data class FaceResult(
    val box: Rect,
    val yawDegrees: Float? = null,
    val pitchDegrees: Float? = null,
    val rollDegrees: Float? = null,
    val trackingId: Int? = null,
    val landmarks: FaceLandmarks? = null,
) {
    /** Where this face is in the left-right flipped frame (see CameraFrame.mirrored). */
    fun mirrored(frameWidth: Int) = FaceResult(
        box = Rect(frameWidth - box.right, box.top, frameWidth - box.left, box.bottom),
        yawDegrees = yawDegrees?.let { -it },
        pitchDegrees = pitchDegrees,
        rollDegrees = rollDegrees?.let { -it },
        trackingId = trackingId,
        landmarks = landmarks?.mirrored(frameWidth),
    )
}
