package com.jim.studentlens.gestures

import kotlin.math.abs
import kotlin.math.hypot

/** One point of a hand, as a fraction of the camera image (0..1, x to the right, y down). */
data class HandPoint(val x: Float, val y: Float)

enum class Gesture {
    /** The hand moved quickly to the left (as the wearer sees it – the camera faces forward). */
    SWIPE_LEFT,
    SWIPE_RIGHT,
    /** The hand moved quickly upwards. */
    SWIPE_UP,
    SWIPE_DOWN,
    /** An open hand (all five fingers out) held still for a moment. */
    OPEN_PALM,
}

/** Tunable numbers for [GestureDetector]. */
data class GestureConfig(
    /** A swipe must cover at least this fraction of the image width (height, for up/down)... */
    val swipeMinDistance: Float = 0.2f,
    /** ...within this time. */
    val swipeWindowMs: Long = 600,
    /** ...and be at least this many times more along its direction than across it. */
    val swipeMinStraightness: Float = 2f,
    /** No new gesture this soon after one (the hand coming back must not swipe the other way). */
    val cooldownMs: Long = 800,
    /** An open palm must be held this long... */
    val palmHoldMs: Long = 600,
    /** ...moving at most this many hand sizes meanwhile (so a swipe with an open hand isn't a palm). */
    val palmMaxMovement: Float = 0.35f,
)

/**
 * Turns hand landmarks (MediaPipe's 21 points per hand, one hand per frame)
 * into gestures. Our own rules, no trained model:
 *
 *  - Swipe: the palm centre moves at least swipeMinDistance within
 *    swipeWindowMs, mostly in one direction: left, right, up or down.
 *    A diagonal movement is none of them.
 *  - Open palm: the four fingers are straight (each tip farther from the wrist
 *    than its middle joint) and the thumb is spread, held still for palmHoldMs.
 *    Fires once; the hand must close or leave before it fires again.
 *
 * MediaPipe's landmark numbering: 0 wrist; thumb 1–4; index 5–8; middle 9–12;
 * ring 13–16; pinky 17–20 (base joint, middle joints, tip).
 *
 * Not thread-safe: feed it from one thread.
 */
class GestureDetector(private val config: GestureConfig = GestureConfig()) {

    private class Sample(val timeMs: Long, val x: Float, val y: Float)

    private val history = ArrayDeque<Sample>()
    private var lastGestureMs = Long.MIN_VALUE / 2
    private var palmSinceMs: Long? = null
    private var palmStart: Sample? = null
    private var palmFired = false

    /** [hand] = the 21 points, or null when no hand is in view. Returns a gesture when one just happened. */
    fun update(timeMs: Long, hand: List<HandPoint>?): Gesture? {
        if (hand == null || hand.size < 21) {
            reset()
            return null
        }
        val size = handSize(hand)
        if (size <= 0f) return null
        val centre = palmCentre(hand)
        val now = Sample(timeMs, centre.x, centre.y)
        history.addLast(now)
        while (history.isNotEmpty() && timeMs - history.first().timeMs > config.swipeWindowMs) history.removeFirst()

        val coolingDown = timeMs - lastGestureMs < config.cooldownMs

        // Swipe: compare with the oldest position still in the window
        val first = history.first()
        val dx = now.x - first.x
        val dy = now.y - first.y
        if (!coolingDown && abs(dx) >= config.swipeMinDistance && abs(dx) >= config.swipeMinStraightness * abs(dy)) {
            fired(timeMs)
            return if (dx < 0) Gesture.SWIPE_LEFT else Gesture.SWIPE_RIGHT
        }
        // Image y grows downwards: moving the hand up makes dy negative
        if (!coolingDown && abs(dy) >= config.swipeMinDistance && abs(dy) >= config.swipeMinStraightness * abs(dx)) {
            fired(timeMs)
            return if (dy < 0) Gesture.SWIPE_UP else Gesture.SWIPE_DOWN
        }

        // Open palm, held still
        if (!isOpenPalm(hand, size)) {
            palmSinceMs = null
            palmStart = null
            palmFired = false
            return null
        }
        val start = palmStart
        if (start == null || hypot(now.x - start.x, now.y - start.y) > config.palmMaxMovement * size) {
            palmSinceMs = timeMs
            palmStart = now
            return null
        }
        if (!palmFired && !coolingDown && timeMs - (palmSinceMs ?: timeMs) >= config.palmHoldMs) {
            palmFired = true
            fired(timeMs)
            return Gesture.OPEN_PALM
        }
        return null
    }

    private fun fired(timeMs: Long) {
        lastGestureMs = timeMs
        history.clear()
    }

    private fun reset() {
        history.clear()
        palmSinceMs = null
        palmStart = null
        palmFired = false
    }

    companion object {
        private val FINGERS = listOf(8 to 6, 12 to 10, 16 to 14, 20 to 18) // tip to middle joint

        /** Wrist to the middle finger's base: a size that doesn't change when fingers bend. */
        fun handSize(h: List<HandPoint>) = dist(h[0], h[9])

        fun palmCentre(h: List<HandPoint>): HandPoint {
            val ids = intArrayOf(0, 5, 9, 13, 17)
            return HandPoint(ids.map { h[it].x }.average().toFloat(), ids.map { h[it].y }.average().toFloat())
        }

        /** All four fingers straight and the thumb spread away from the index finger's base. */
        fun isOpenPalm(h: List<HandPoint>, size: Float = handSize(h)): Boolean {
            val wrist = h[0]
            val fingersOut = FINGERS.all { (tip, middle) -> dist(wrist, h[tip]) > dist(wrist, h[middle]) * 1.15f }
            val thumbOut = dist(h[4], h[5]) > 0.5f * size
            return fingersOut && thumbOut
        }

        private fun dist(a: HandPoint, b: HandPoint) = hypot(a.x - b.x, a.y - b.y)
    }
}
