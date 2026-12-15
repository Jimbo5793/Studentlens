package com.jim.studentlens.recognition

/** A point in frame pixels. */
data class Point(val x: Float, val y: Float)

/**
 * Five points on a face, in frame pixels, named by the SIDE OF THE IMAGE they
 * are on: [leftEye] is the eye on the left of the picture.
 *
 * Image sides are used because the reference positions the face is aligned to
 * (FaceAligner.REFERENCE) are image positions too.
 *
 * ML Kit's names match this: checked on real photos, FaceLandmark.LEFT_EYE is the
 * eye on the left of the image (although its documentation speaks of the
 * "subject's" left eye). [isPlausible] guards against a mix-up anyway.
 */
data class FaceLandmarks(
    val leftEye: Point,
    val rightEye: Point,
    val nose: Point,
    val leftMouth: Point,
    val rightMouth: Point,
) {
    /** The same points moved by ([dx], [dy]) – e.g. from a tile of a photo into the whole photo. */
    fun translated(dx: Float, dy: Float): FaceLandmarks {
        fun move(p: Point) = Point(p.x + dx, p.y + dy)
        return FaceLandmarks(move(leftEye), move(rightEye), move(nose), move(leftMouth), move(rightMouth))
    }

    /** In the same order as FaceAligner.REFERENCE. */
    fun points(): List<Point> = listOf(leftEye, rightEye, nose, leftMouth, rightMouth)

    /**
     * Left really is left of right for both eyes and mouth corners. If not, the
     * points are swapped or wrong, and aligning with them would shrink the face to
     * nothing (a face can't be turned into its mirror image by rotating it).
     */
    fun isPlausible(): Boolean = leftEye.x < rightEye.x && leftMouth.x < rightMouth.x

    /**
     * The same face in the left-right flipped frame (see CameraFrame.mirrored):
     * x is flipped, and what was on the right of the image is now on the left.
     */
    fun mirrored(frameWidth: Int): FaceLandmarks {
        fun flip(p: Point) = Point(frameWidth - p.x, p.y)
        return FaceLandmarks(
            leftEye = flip(rightEye),
            rightEye = flip(leftEye),
            nose = flip(nose),
            leftMouth = flip(rightMouth),
            rightMouth = flip(leftMouth),
        )
    }
}
