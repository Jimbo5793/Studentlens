package com.jim.studentlens.display

/**
 * Numbers for the debug overlay, produced once per frame by the pipeline.
 * Null means "not available for this frame" (e.g. no face, or matching skipped).
 */
data class DebugInfo(
    val faceCount: Int,
    val yawDegrees: Float?,
    val pitchDegrees: Float?,
    val sharpness: Float?,
    /** Why a name is or isn't shown, e.g. "not frontal", "agreeing 3/5", "showing". */
    val status: String,
    val bestName: String?,
    val bestScore: Float?,
    val secondBestScore: Float?,
    val margin: Float?,
    val detectionMs: Long,
    val embeddingMs: Long?,
    val matchingMs: Long?,
    /** From the start of processing the frame until the card was updated. */
    val totalMs: Long,
)
