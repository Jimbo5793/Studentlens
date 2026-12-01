package com.jim.studentlens.recognition

/**
 * How a face is cut out for MobileFaceNet. Each way gives different numbers, so
 * each has its own model id (FaceTemplate.model): templates made in different
 * ways are never compared.
 *
 *  - [UPRIGHT_CROP]: a square around the detector's box, levelled by the head's
 *    tilt (FaceCropper.cropUpright). Version 0.1.
 *  - [ALIGNED]: the five landmarks moved onto fixed positions (FaceAligner), as
 *    MobileFaceNet's training faces were. Falls back to the square crop when a
 *    face has no usable landmarks.
 *
 * The app runs [CURRENT]; the accuracy check compares both on the same photos.
 * (On 400 test photos, aligned faces were recognised correctly 78% of the time
 * at 0.6 instead of 46%, with no wrong names in either.)
 */
enum class FacePreparation(val modelId: String, val aligned: Boolean) {
    UPRIGHT_CROP(MobileFaceNetEmbedder.LEGACY_MODEL_ID, aligned = false),
    ALIGNED(MobileFaceNetEmbedder.MODEL_ID, aligned = true);

    companion object {
        val CURRENT = ALIGNED
    }
}
