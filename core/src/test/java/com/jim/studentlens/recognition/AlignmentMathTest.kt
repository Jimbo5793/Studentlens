package com.jim.studentlens.recognition

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class AlignmentMathTest {

    private val square = listOf(Point(0f, 0f), Point(10f, 0f), Point(10f, 10f), Point(0f, 10f))

    private fun assertClose(expected: Point, actual: Point, tolerance: Float = 1e-3f) {
        assertEquals(expected.x, actual.x, tolerance)
        assertEquals(expected.y, actual.y, tolerance)
    }

    @Test
    fun recoversAKnownRotationScaleAndShift() {
        // 30 degrees, twice the size, shifted by (5, -7)
        val angle = PI / 6
        val known = SimilarityTransform((2 * cos(angle)).toFloat(), (2 * sin(angle)).toFloat(), 5f, -7f)
        val fitted = SimilarityTransform.fit(square, square.map(known::apply))
        assertEquals(known.a, fitted.a, 1e-4f)
        assertEquals(known.b, fitted.b, 1e-4f)
        assertEquals(known.tx, fitted.tx, 1e-3f)
        assertEquals(known.ty, fitted.ty, 1e-3f)
    }

    @Test
    fun theIdentityFitsPointsOntoThemselves() {
        val t = SimilarityTransform.fit(FaceAligner.REFERENCE, FaceAligner.REFERENCE)
        FaceAligner.REFERENCE.forEach { assertClose(it, t.apply(it)) }
    }

    @Test
    fun withNoisyPointsTheErrorIsSharedOut() {
        // One point is off by 2 pixels: a least-squares fit spreads the error, it doesn't follow that point
        val target = square.toMutableList().also { it[2] = Point(12f, 10f) }
        val t = SimilarityTransform.fit(square, target)
        val errors = square.indices.map { val p = t.apply(square[it]); hypot(p.x - target[it].x, p.y - target[it].y) }
        assertEquals(0.0, (errors.max() - 1f).toDouble(), 0.5) // about 1 px each, not 2 px for one
        assertEquals(0.0, atan2(t.b, t.a).toDouble(), 0.1)     // still (almost) no rotation
    }

    @Test
    fun aTiltedFaceIsLevelled() {
        // Eyes 40 px apart, tilted by 20 degrees: the eyes must come out level
        val angle = 20 * PI / 180
        fun rotate(p: Point) = Point((p.x * cos(angle) - p.y * sin(angle)).toFloat(), (p.x * sin(angle) + p.y * cos(angle)).toFloat())
        val face = FaceAligner.REFERENCE.map { rotate(Point(it.x * 1.5f + 100f, it.y * 1.5f + 50f)) }
        val landmarks = FaceLandmarks(face[0], face[1], face[2], face[3], face[4])
        val t = FaceAligner.transformFor(landmarks, 112)
        landmarks.points().zip(FaceAligner.REFERENCE).forEach { (p, ref) -> assertClose(ref, t.apply(p), 1e-2f) }
    }

    @Test
    fun correctlyNamedPointsAlignAtFullSize() {
        // Image-left eye at x 40, as ML Kit reports it: the face keeps its size and stays upright
        val l = FaceLandmarks(Point(40f, 50f), Point(70f, 50f), Point(55f, 70f), Point(42f, 90f), Point(68f, 90f))
        val t = FaceAligner.transformFor(l, 112)
        assertEquals(0.0, atan2(t.b, t.a).toDouble(), 0.05)
        assertEquals(1.06, hypot(t.a, t.b).toDouble(), 0.01) // worked out by hand from the least-squares formula
        assertEquals(true, l.isPlausible())
    }

    @Test
    fun swappedLeftAndRightAreCaughtBecauseTheyWouldShrinkTheFace() {
        // The bug this guards against: left/right swapped. No rotation can mirror a face,
        // so the best fit shrinks it to almost nothing – every face then looks alike.
        val swapped = FaceLandmarks(Point(70f, 50f), Point(40f, 50f), Point(55f, 70f), Point(68f, 90f), Point(42f, 90f))
        val correct = FaceLandmarks(Point(40f, 50f), Point(70f, 50f), Point(55f, 70f), Point(42f, 90f), Point(68f, 90f))
        assertEquals(false, swapped.isPlausible())
        fun scale(l: FaceLandmarks) = FaceAligner.transformFor(l, 112).let { hypot(it.a, it.b) }
        assertEquals(true, scale(swapped) < scale(correct) / 2) // 0.30 vs 1.06
    }

    @Test
    fun mirroredLandmarksSwapSides() {
        val l = FaceLandmarks(Point(40f, 50f), Point(70f, 50f), Point(55f, 70f), Point(42f, 90f), Point(68f, 90f))
        val m = l.mirrored(frameWidth = 200)
        assertEquals(Point(130f, 50f), m.leftEye)   // was the right eye at x 70
        assertEquals(Point(160f, 50f), m.rightEye)
        assertEquals(Point(132f, 90f), m.leftMouth)
        assertEquals(Point(145f, 70f), m.nose)
    }
}
