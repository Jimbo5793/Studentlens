package com.jim.studentlens.snapshot

import kotlin.math.abs

/**
 * Why a face was not (confidently) recognised – for the heat map and the
 * markers in the glasses. Image problems come first: they say what to change
 * (light, distance, angle); the matching outcomes come last.
 */
enum class FaceIssue(val label: String, val isImageProblem: Boolean) {
    NONE("recognised", false),
    CUT_OFF("cut off at the edge", true),
    TOO_FAR("too far / too small", true),
    TOO_DARK("too dark", true),
    TOO_BRIGHT("too bright", true),
    FLAT_LIGHT("low contrast", true),
    BLURRY("blurry", true),
    TURNED_AWAY("turned away", true),
    COVERED("partly covered", true),
    LOOK_ALIKE("look-alike", false),
    UNCERTAIN("not sure", false),
    NOT_RECOGNISED("not recognised / not enrolled", false),
    ;

    /** Short form for the glasses. */
    val short: String get() = when (this) {
        NONE -> "OK"
        CUT_OFF -> "EDGE"
        TOO_FAR -> "FAR"
        TOO_DARK -> "DARK"
        TOO_BRIGHT -> "BRIGHT"
        FLAT_LIGHT -> "FLAT"
        BLURRY -> "BLUR"
        TURNED_AWAY -> "TURNED"
        COVERED -> "COVERED"
        LOOK_ALIKE -> "LOOK-ALIKE"
        UNCERTAIN -> "UNSURE"
        NOT_RECOGNISED -> "UNKNOWN"
    }
}

/**
 * Measurements of one face, numbers only.
 * [brightness] and [contrast]: mean and standard deviation of the grey levels
 * (0–255) of the 112x112 face the model sees; [sharpness]: variance of its
 * Laplacian (see FaceQuality).
 */
data class FaceMeasure(
    val sizePx: Int,
    val brightness: Float,
    val contrast: Float,
    val sharpness: Float,
    val yawDegrees: Float?,
    val pitchDegrees: Float?,
    /** All five landmarks found (missing ones usually mean a hand, mask or hair in the way). */
    val hasLandmarks: Boolean,
    /** The box is cut off by the edge of the photo. */
    val clipped: Boolean,
)

/** Limits for [FaceIssues.classify]; see RecognitionConfig for the values used. */
data class IssueLimits(
    val minFacePx: Int,
    val darkBelow: Float,
    val brightAbove: Float,
    val flatBelow: Float,
    val blurBelow: Float,
    val maxYawDegrees: Float,
    val maxPitchDegrees: Float,
    val strictScore: Float,
    val reviewMinScore: Float,
    val minMargin: Float,
)

object FaceIssues {

    /** The first image problem of a face, or null if the picture of it is fine. */
    fun imageProblem(m: FaceMeasure, limits: IssueLimits): FaceIssue? = when {
        m.clipped -> FaceIssue.CUT_OFF
        m.sizePx < limits.minFacePx -> FaceIssue.TOO_FAR
        m.brightness < limits.darkBelow -> FaceIssue.TOO_DARK
        m.brightness > limits.brightAbove -> FaceIssue.TOO_BRIGHT
        m.contrast < limits.flatBelow -> FaceIssue.FLAT_LIGHT
        m.sharpness < limits.blurBelow -> FaceIssue.BLURRY
        abs(m.yawDegrees ?: 0f) > limits.maxYawDegrees || abs(m.pitchDegrees ?: 0f) > limits.maxPitchDegrees -> FaceIssue.TURNED_AWAY
        !m.hasLandmarks -> FaceIssue.COVERED
        else -> null
    }

    /**
     * The face's issue: NONE when it was confidently recognised; otherwise the
     * image problem if there is one (that is the likely cause), else what the
     * matching found: a look-alike (good score, too close to someone else),
     * not sure (score in the review range), or nobody (not enrolled or no match).
     */
    fun classify(m: FaceMeasure, bestScore: Float?, margin: Float?, confident: Boolean, limits: IssueLimits): FaceIssue {
        if (confident) return FaceIssue.NONE
        imageProblem(m, limits)?.let { return it }
        val score = bestScore ?: return FaceIssue.NOT_RECOGNISED
        return when {
            score >= limits.strictScore && (margin ?: 1f) < limits.minMargin -> FaceIssue.LOOK_ALIKE
            score >= limits.reviewMinScore -> FaceIssue.UNCERTAIN
            else -> FaceIssue.NOT_RECOGNISED
        }
    }
}
