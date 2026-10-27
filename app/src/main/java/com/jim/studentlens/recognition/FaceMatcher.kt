package com.jim.studentlens.recognition

import com.jim.studentlens.camera.CameraFrame

/**
 * Finds faces in a frame and turns a face into a template (a list of numbers
 * describing it), so that faces can be compared. Comparing against enrolled
 * templates is added in Milestone 6.
 *
 * Implementations:
 *  - OpenSourceMatcher (now)   – ML Kit detection + MobileFaceNet embeddings
 *  - RokidMatcher      (later) – the glasses vendor's own face SDK
 *
 * All methods block; call them on a background thread.
 */
interface FaceMatcher {
    fun detectFaces(frame: CameraFrame): List<FaceResult>
    fun createTemplate(frame: CameraFrame, face: FaceResult): FloatArray
    fun close()
}
