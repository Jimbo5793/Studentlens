package com.jim.studentlens

import com.jim.studentlens.recognition.RecognitionMode

/**
 * Every tunable number in one place, so nothing is hard-coded across the code.
 * Experiments only need changes here.
 */
data class RecognitionConfig(
    // --- Recognition: when to show a name (all must hold, see IdentityDecider) ---
    /** Only try to match faces turned at most this far left/right (degrees). */
    val recognitionMaxYawDegrees: Float = 35f,
    /** Best student's similarity must be at least this (corridor mode: compared with everyone on the phone). */
    val matchThreshold: Float = 0.6f,
    /**
     * The same in class mode, where only the lecture's groups are compared, so
     * there are far fewer people a face could be mistaken for. The margin and
     * the consecutive frames stay the same: they are what separates look-alikes.
     */
    val classMatchThreshold: Float = 0.55f,
    /** Best minus second-best similarity must be at least this. */
    val minMargin: Float = 0.1f,
    /** The same student must win this many frames in a row. */
    val requiredConsecutiveFrames: Int = 5,
    /**
     * Once confirmed, a name stays on its face while the face is in view (see
     * MultiFaceRecognizer). If the face is not detected for longer than this, it is gone.
     */
    val lostFaceGraceMs: Long = 500,

    // --- Attendance: a stricter rule than showing a name (see MultiFaceRecognizer) ---
    /**
     * Names are shown with the mode's normal rule. Marking someone present is a
     * record, so it needs more: this score (with the same minMargin) on
     * attendanceConsecutiveChecks checks of the face in a row. Must not be below
     * matchThreshold or classMatchThreshold.
     */
    val attendanceThreshold: Float = 0.65f,
    val attendanceConsecutiveChecks: Int = 8,
    /**
     * An expected student who is not yet present but was the best match of a face
     * with at least this score goes on the review list – for the teacher to confirm,
     * never marked automatically...
     */
    val reviewMinScore: Float = 0.5f,
    /** ...once this has happened on at least this many checks (one bad frame is not enough). */
    val reviewMinChecks: Int = 3,

    // --- Snapshot attendance: high-resolution room photos (see SnapshotAnalyzer) ---
    /** While attendance is on, a photo is taken at a random moment between these two waits. */
    val snapshotMinIntervalMs: Long = 20_000,
    val snapshotMaxIntervalMs: Long = 60_000,
    /** The photo is searched for faces in tiles of at most this size (pixels)... */
    val snapshotTileSize: Int = 1100,
    /** ...overlapping by this fraction, so a face on a border is whole in one tile. */
    val snapshotTileOverlap: Float = 0.25f,
    /**
     * A photo is one look, not several frames in a row, so it needs a higher
     * score than live attendance to mark someone present (plus the usual margin).
     */
    val snapshotStrictScore: Float = 0.70f,

    // --- Why a face failed (heat map, snapshot markers; see FaceIssues) ---
    /** Faces narrower than this (pixels) are "too far" to recognise reliably. */
    val issueMinFacePx: Int = 48,
    /** Mean grey level of the face (0–255) below which it is "too dark", above which "too bright". */
    val issueDarkBelow: Float = 60f,
    val issueBrightAbove: Float = 210f,
    /** Standard deviation of the face's grey levels below which the light is "flat". */
    val issueFlatBelow: Float = 18f,
    /** Head tilted up/down more than this is "turned away" (left/right uses recognitionMaxYawDegrees). */
    val issueMaxPitchDegrees: Float = 30f,

    // --- Several faces at once (see MultiFaceRecognizer) ---
    /** Faces turned into templates per frame; the others wait their turn, so the frame rate stays up. */
    val maxFacesPerFrame: Int = 2,
    /** A named face is checked again this often, so a mix-up corrects itself. */
    val recheckIntervalMs: Long = 1000,

    // --- Crosshair: which face is checked first, gets the card and is enrolled (see FaceSelector) ---
    /**
     * The face closest to the crosshair is the "primary" face. The face already
     * chosen stays chosen unless another is closer by more than this fraction
     * of its width (or the crosshair is on the other face), to avoid flicker.
     */
    val crosshairSwitchMargin: Float = 0.5f,

    // --- Learning: extra templates collected while recognising (see TemplateLearner) ---
    /** Only learn when the score is at least this… */
    val learnMinScore: Float = 0.75f,
    /** …and beats the second-best student by at least this. */
    val learnMinMargin: Float = 0.25f,
    /**
     * The face must also match the student's own enrolment at least this well –
     * as much as a face must resemble someone to get their name (matchThreshold),
     * so a learned view never resembles the enrolment less than a recognised face.
     */
    val learnAnchorMinScore: Float = 0.6f,
    /** Skip faces this similar to a template the student already has (nothing new). */
    val learnMaxSimilarity: Float = 0.9f,
    /** Learn at most one template per student this often. */
    val learnIntervalMs: Long = 3000,
    /** Learned templates kept per student; the oldest is replaced after that. */
    val learnMaxTemplates: Int = 15,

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
) {
    /** The limits for naming why a face failed; [strictScore] is the score that would have counted. */
    fun issueLimits(strictScore: Float) = com.jim.studentlens.snapshot.IssueLimits(
        minFacePx = issueMinFacePx,
        darkBelow = issueDarkBelow,
        brightAbove = issueBrightAbove,
        flatBelow = issueFlatBelow,
        blurBelow = minSharpness,
        maxYawDegrees = recognitionMaxYawDegrees,
        maxPitchDegrees = issueMaxPitchDegrees,
        strictScore = strictScore,
        reviewMinScore = reviewMinScore,
        minMargin = minMargin,
    )

    /** The settings for [mode]: class mode uses the lower class threshold. */
    fun forMode(mode: RecognitionMode): RecognitionConfig = when (mode) {
        is RecognitionMode.Class -> copy(matchThreshold = classMatchThreshold)
        RecognitionMode.Corridor -> this
    }
}
