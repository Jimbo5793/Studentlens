package com.jim.studentlens.gestures

import kotlin.math.abs
import kotlin.math.hypot

/** One point of a hand, as a fraction of the camera image (0..1, x to the right, y down). */
data class HandPoint(val x: Float, val y: Float)

sealed interface Gesture {
    /** The hand moved quickly to the left (as the wearer sees it – the camera faces forward). */
    data object SWIPE_LEFT : Gesture
    data object SWIPE_RIGHT : Gesture
    /** The hand moved quickly upwards. */
    data object SWIPE_UP : Gesture
    data object SWIPE_DOWN : Gesture

    /**
     * Thumb and index finger touching in a ring ("OK" sign), held still: whatever is
     * seen through the ring. Centre and radius of the hole as fractions of the image
     * (x of its width, y and radius of its height).
     */
    data class Ring(val x: Float, val y: Float, val radius: Float) : Gesture
}

/** Tunable numbers for [GestureDetector]. */
data class GestureConfig(
    /** A swipe must cover at least this fraction of the image width (height, for up/down)... */
    val swipeMinDistance: Float = 0.2f,
    /** ...within this time. */
    val swipeWindowMs: Long = 600,
    /** ...and be at least this many times more along its direction than across it (else it is nothing). */
    val swipeMinStraightness: Float = 2.5f,
    /** No new gesture this soon after one. */
    val cooldownMs: Long = 500,
    /**
     * After a swipe, the opposite direction is ignored this long: bringing the hand
     * back is not a swipe. (Seen on the phone: scrolling by moving the hand up and
     * down gave UP, DOWN, UP – each return undid the scroll.)
     */
    val oppositeBlockMs: Long = 1500,
    /** Swipes count only once the hand has been in view this long (raising it into view is a movement too). */
    val settleMs: Long = 300,
    /** A ring must be held this long... */
    val ringHoldMs: Long = 400,
    /** ...moving at most this many hand sizes meanwhile (aiming, not waving). */
    val ringMaxMovement: Float = 0.3f,
)

/**
 * Turns hand landmarks (MediaPipe's 21 points per hand, one hand per frame)
 * into gestures. Our own rules, no trained model:
 *
 *  - Swipe: the palm centre moves at least swipeMinDistance within
 *    swipeWindowMs, mostly in one direction: left, right, up or down.
 *    A slanted movement is none of them. Bringing the hand back (the opposite
 *    direction, within oppositeBlockMs) and raising it into view don't count.
 *  - Ring: thumb tip and index fingertip touch, with an open loop between
 *    them, and the middle finger is up (an "OK" sign, so a closed fist with
 *    the thumb on the index finger isn't one); held still for ringHoldMs.
 *    Fires once; the ring must open or the hand leave before it fires again.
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
    private var lastSwipe: Gesture? = null
    private var handSinceMs: Long? = null
    private var ringSinceMs: Long? = null
    private var ringStart: Sample? = null
    private var ringFired = false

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

        val since = handSinceMs ?: timeMs.also { handSinceMs = it }
        val coolingDown = timeMs - lastGestureMs < config.cooldownMs
        val settled = timeMs - since >= config.settleMs

        // Swipe: compare with the oldest position still in the window
        val first = history.first()
        val dx = now.x - first.x
        val dy = now.y - first.y
        val swipe = when {
            abs(dx) >= config.swipeMinDistance && abs(dx) >= config.swipeMinStraightness * abs(dy) ->
                if (dx < 0) Gesture.SWIPE_LEFT else Gesture.SWIPE_RIGHT
            // Image y grows downwards: moving the hand up makes dy negative
            abs(dy) >= config.swipeMinDistance && abs(dy) >= config.swipeMinStraightness * abs(dx) ->
                if (dy < 0) Gesture.SWIPE_UP else Gesture.SWIPE_DOWN
            else -> null
        }
        if (swipe != null && settled && !coolingDown) {
            val comingBack = swipe == opposite(lastSwipe) && timeMs - lastGestureMs < config.oppositeBlockMs
            if (comingBack) {
                // Forget the return stroke, but don't start a pause: the next real stroke follows at once
                history.clear()
                return null
            }
            fired(timeMs)
            lastSwipe = swipe
            return swipe
        }

        // Ring, held still
        if (!isRing(hand, size)) {
            ringSinceMs = null
            ringStart = null
            ringFired = false
            return null
        }
        val start = ringStart
        if (start == null || hypot(now.x - start.x, now.y - start.y) > config.ringMaxMovement * size) {
            ringSinceMs = timeMs
            ringStart = now
            return null
        }
        if (!ringFired && !coolingDown && timeMs - (ringSinceMs ?: timeMs) >= config.ringHoldMs) {
            ringFired = true
            fired(timeMs)
            return ring(hand)
        }
        return null
    }

    private fun fired(timeMs: Long) {
        lastGestureMs = timeMs
        history.clear()
    }

    private fun reset() {
        history.clear()
        handSinceMs = null
        ringSinceMs = null
        ringStart = null
        ringFired = false
    }

    companion object {
        private fun opposite(g: Gesture?): Gesture? = when (g) {
            Gesture.SWIPE_LEFT -> Gesture.SWIPE_RIGHT
            Gesture.SWIPE_RIGHT -> Gesture.SWIPE_LEFT
            Gesture.SWIPE_UP -> Gesture.SWIPE_DOWN
            Gesture.SWIPE_DOWN -> Gesture.SWIPE_UP
            else -> null
        }

        /** The joints around the hole of a thumb–index ring. */
        private val RING_POINTS = intArrayOf(2, 3, 4, 5, 6, 7, 8)

        /** Wrist to the middle finger's base: a size that doesn't change when fingers bend. */
        fun handSize(h: List<HandPoint>) = dist(h[0], h[9])

        fun palmCentre(h: List<HandPoint>): HandPoint {
            val ids = intArrayOf(0, 5, 9, 13, 17)
            return HandPoint(ids.map { h[it].x }.average().toFloat(), ids.map { h[it].y }.average().toFloat())
        }

        /**
         * Thumb tip on the index fingertip, an open loop between them (thumb and index
         * middle joints apart), and the middle finger up.
         */
        fun isRing(h: List<HandPoint>, size: Float = handSize(h)): Boolean {
            val touching = dist(h[4], h[8]) < 0.35f * size
            val loopOpen = dist(h[3], h[6]) > 0.35f * size
            val middleUp = dist(h[0], h[12]) > dist(h[0], h[10]) * 1.1f
            return touching && loopOpen && middleUp
        }

        /** The ring's hole: the middle of the joints around it, and their average distance from it. */
        fun ring(h: List<HandPoint>): Gesture.Ring {
            val cx = RING_POINTS.map { h[it].x }.average().toFloat()
            val cy = RING_POINTS.map { h[it].y }.average().toFloat()
            val r = RING_POINTS.map { dist(h[it], HandPoint(cx, cy)) }.average().toFloat()
            return Gesture.Ring(cx, cy, r)
        }

        private fun dist(a: HandPoint, b: HandPoint) = hypot(a.x - b.x, a.y - b.y)
    }
}
