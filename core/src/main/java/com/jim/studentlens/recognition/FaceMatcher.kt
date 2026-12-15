package com.jim.studentlens.recognition

import com.jim.studentlens.camera.CameraFrame

/**
 * Finds faces in a frame and turns a face into a template (a list of numbers
 * describing it), so that faces can be compared. Comparing against enrolled
 * templates is done by StudentRanker.
 *
 * Implementation: OpenSourceMatcher – ML Kit detection + MobileFaceNet
 * embeddings. Another face engine can be added behind this interface.
 *
 * All methods block; call them on a background thread.
 */
interface FaceMatcher {
    /** Which model makes this matcher's templates (stored with each template, see FaceTemplate.model). */
    val modelId: String

    /**
     * [photo] = true for a single, unrelated image (gallery photo); false for the
     * next frame of the camera stream, where faces are followed from frame to frame.
     */
    fun detectFaces(frame: CameraFrame, photo: Boolean = false): List<FaceResult>
    fun createTemplate(frame: CameraFrame, face: FaceResult): FloatArray
    fun close()

    /**
     * For a tile of a high-resolution photo (snapshot attendance): finds smaller
     * faces than [detectFaces] does, without shrinking the image first.
     */
    fun detectSmallFaces(frame: CameraFrame): List<FaceResult> = detectFaces(frame, photo = true)

    /** The face exactly as the model sees it (e.g. 112x112, aligned), or null if this matcher can't say. */
    fun preparedFace(frame: CameraFrame, face: FaceResult): android.graphics.Bitmap? = null

    /** A template of an already prepared face (see [preparedFace]), or null if not supported. */
    fun templateOfPrepared(face: android.graphics.Bitmap): FloatArray? = null
}
