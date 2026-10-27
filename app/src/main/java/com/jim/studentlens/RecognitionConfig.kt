package com.jim.studentlens

/**
 * Every tunable number in one place, so nothing is hard-coded across the code.
 * Experiments only need changes here (later this can back a settings screen).
 */
data class RecognitionConfig(
    // --- Recognition: when to show a name (all must hold, see IdentityDecider) ---
    /** Only try to match faces turned at most this far left/right (degrees). */
    val recognitionMaxYawDegrees: Float = 20f,
    /** Best student's similarity must be at least this. */
    val matchThreshold: Float = 0.6f,
    /** Best minus second-best similarity must be at least this. */
    val minMargin: Float = 0.1f,
    /** The same student must win this many frames in a row. */
    val requiredConsecutiveFrames: Int = 5,

    // --- Enrolment quality (both modes) ---
    /**
     * Minimum face width in pixels. 112 = the model's input size: a smaller face
     * would have to be enlarged, which adds no detail.
     */
    val minFaceSizePx: Int = 112,
    /** Minimum sharpness (variance of Laplacian on the 112x112 face) – below is "blurry". */
    val minSharpness: Float = 50f,
    /** "Roughly frontal": max head turn / tilt in degrees for a single photo or the straight pose. */
    val enrolFrontalMaxDegrees: Float = 15f,

    // --- Camera capture ---
    /** After pressing Capture, keep trying frames for this long before giving up. */
    val captureWindowMs: Long = 1500,

    // --- Multi-capture enrolment (optional mode, see AppSettings) ---
    /** Captures needed before "Finish" is allowed (the maximum is one per pose step). */
    val minCaptures: Int = 3,
    /** A new capture must have at least this similarity to capture 1 (same person). */
    val sameStudentMinSimilarity: Float = 0.4f,
    val turnMinDegrees: Float = 12f,
    val turnMaxDegrees: Float = 35f,
    val tiltMinDegrees: Float = 8f,
    val tiltMaxDegrees: Float = 30f,
)
