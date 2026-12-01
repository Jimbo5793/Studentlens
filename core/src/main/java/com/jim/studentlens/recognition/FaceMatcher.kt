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

    fun detectFaces(frame: CameraFrame): List<FaceResult>
    fun createTemplate(frame: CameraFrame, face: FaceResult): FloatArray
    fun close()
}
