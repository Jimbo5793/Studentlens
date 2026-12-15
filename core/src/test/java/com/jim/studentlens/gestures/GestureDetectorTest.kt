package com.jim.studentlens.gestures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureDetectorTest {

    /**
     * A right hand, palm facing the camera, wrist at ([x], [y]), hand size 0.1.
     * [open] = fingers straight and thumb out; otherwise a fist.
     */
    private fun hand(x: Float, y: Float, open: Boolean): List<HandPoint> {
        val p = MutableList(21) { HandPoint(x, y) }
        fun set(i: Int, dx: Float, dy: Float) { p[i] = HandPoint(x + dx, y + dy) }
        // Finger bases, 0.1 above the wrist
        set(5, -0.03f, -0.1f); set(9, 0f, -0.1f); set(13, 0.03f, -0.1f); set(17, 0.06f, -0.09f)
        val fingers = listOf(5, 9, 13, 17)
        for (base in fingers) {
            val b = p[base]
            if (open) {
                p[base + 1] = HandPoint(b.x, b.y - 0.03f)
                p[base + 2] = HandPoint(b.x, b.y - 0.05f)
                p[base + 3] = HandPoint(b.x, b.y - 0.07f)
            } else { // curled back towards the palm
                p[base + 1] = HandPoint(b.x, b.y - 0.02f)
                p[base + 2] = HandPoint(b.x, b.y + 0.01f)
                p[base + 3] = HandPoint(b.x, b.y + 0.03f)
            }
        }
        // Thumb
        set(1, -0.03f, -0.03f); set(2, -0.05f, -0.05f)
        if (open) { set(3, -0.08f, -0.06f); set(4, -0.11f, -0.07f) } else { set(3, -0.04f, -0.07f); set(4, -0.02f, -0.08f) }
        return p
    }

    @Test
    fun aQuickSidewaysMoveIsASwipe() {
        val d = GestureDetector()
        var t = 0L
        var g: Gesture? = null
        for (i in 0..10) { // 0.3 of the width in 330 ms
            g = d.update(t, hand(0.7f - i * 0.03f, 0.5f, open = false)) ?: g
            t += 33
        }
        assertEquals(Gesture.SWIPE_LEFT, g)
    }

    @Test
    fun theOtherDirectionIsARightSwipe() {
        val d = GestureDetector()
        var g: Gesture? = null
        for (i in 0..10) g = d.update(i * 33L, hand(0.3f + i * 0.03f, 0.5f, open = false)) ?: g
        assertEquals(Gesture.SWIPE_RIGHT, g)
    }

    @Test
    fun aSlowDriftIsNoSwipe() {
        val d = GestureDetector()
        for (i in 0..60) { // 0.3 of the width in 2 s
            assertNull(d.update(i * 33L, hand(0.7f - i * 0.005f, 0.5f, open = false)))
        }
    }

    @Test
    fun movingTheHandUpOrDownIsAnUpOrDownSwipe() {
        var g: Gesture? = null
        val up = GestureDetector()
        for (i in 0..10) g = up.update(i * 33L, hand(0.5f, 0.8f - i * 0.03f, open = false)) ?: g
        assertEquals(Gesture.SWIPE_UP, g)
        g = null
        val down = GestureDetector()
        for (i in 0..10) g = down.update(i * 33L, hand(0.5f, 0.3f + i * 0.03f, open = false)) ?: g
        assertEquals(Gesture.SWIPE_DOWN, g)
    }

    @Test
    fun aDiagonalMoveIsNoSwipe() {
        val d = GestureDetector()
        for (i in 0..10) assertNull(d.update(i * 33L, hand(0.3f + i * 0.03f, 0.3f + i * 0.03f, open = false)))
    }

    @Test
    fun onlyOneSwipeWhileTheHandComesBack() {
        val d = GestureDetector()
        val gestures = mutableListOf<Gesture>()
        var t = 0L
        for (i in 0..10) { d.update(t, hand(0.7f - i * 0.03f, 0.5f, open = false))?.let { gestures += it }; t += 33 }
        for (i in 0..10) { d.update(t, hand(0.4f + i * 0.03f, 0.5f, open = false))?.let { gestures += it }; t += 33 }
        assertEquals(listOf(Gesture.SWIPE_LEFT), gestures)
    }

    /**
     * An "OK" sign: thumb and index finger meet in a ring around (x - 0.06, y - 0.12),
     * middle, ring and little finger up. [closed] = a fist with the thumb on the index finger.
     */
    private fun ringHand(x: Float, y: Float, closed: Boolean = false): List<HandPoint> {
        val p = hand(x, y, open = !closed).toMutableList()
        fun set(i: Int, dx: Float, dy: Float) { p[i] = HandPoint(x + dx, y + dy) }
        if (closed) {
            // Index curled down to the thumb: no loop between them
            set(6, -0.03f, -0.10f); set(7, -0.03f, -0.08f); set(8, -0.03f, -0.07f)
            set(3, -0.04f, -0.07f); set(4, -0.03f, -0.07f)
        } else {
            // Index bent over towards the thumb; thumb up to meet it; a hole between
            set(6, -0.04f, -0.16f); set(7, -0.07f, -0.17f); set(8, -0.09f, -0.14f)
            set(2, -0.05f, -0.05f); set(3, -0.08f, -0.08f); set(4, -0.09f, -0.12f)
        }
        return p
    }

    @Test
    fun aRingHeldStillFiresOnceWithItsCentre() {
        val d = GestureDetector()
        val gestures = mutableListOf<Gesture>()
        for (i in 0..30) d.update(i * 33L, ringHand(0.5f, 0.6f))?.let { gestures += it }
        val ring = gestures.single() as Gesture.Ring
        assertEquals(0.44f, ring.x, 0.03f)
        assertEquals(0.48f, ring.y, 0.04f)
        assertTrue(ring.radius in 0.01f..0.08f)
    }

    @Test
    fun aFistWithTheThumbOnTheIndexFingerIsNoRing() {
        assertFalse(GestureDetector.isRing(ringHand(0.5f, 0.5f, closed = true)))
        assertFalse(GestureDetector.isRing(hand(0.5f, 0.5f, open = true)))
        assertTrue(GestureDetector.isRing(ringHand(0.5f, 0.5f)))
    }

    @Test
    fun aRingMustBeHeldStill() {
        val d = GestureDetector()
        for (i in 0..30) assertNull(d.update(i * 33L, ringHand(0.3f + i * 0.005f, 0.5f))) // drifting slowly: not aimed, not a swipe
    }

    @Test
    fun aRingFiresAgainOnlyAfterItOpens() {
        val d = GestureDetector()
        val gestures = mutableListOf<Gesture>()
        var t = 0L
        repeat(30) { d.update(t, ringHand(0.5f, 0.5f))?.let { gestures += it }; t += 33 }
        repeat(10) { d.update(t, hand(0.5f, 0.5f, open = true))?.let { gestures += it }; t += 33 }
        repeat(30) { d.update(t, ringHand(0.5f, 0.5f))?.let { gestures += it }; t += 33 }
        assertEquals(2, gestures.count { it is Gesture.Ring })
    }

    @Test
    fun scrollingByMovingTheHandUpAndDownOnlyScrollsOneWay() {
        // Up, back down, up, back down – as seen on the phone; each stroke 0.33 s
        val d = GestureDetector()
        val gestures = mutableListOf<Gesture>()
        var t = 0L
        repeat(10) { d.update(t, hand(0.5f, 0.8f, open = true)); t += 33 } // hand raised into view, held
        repeat(2) {
            for (i in 0..10) { d.update(t, hand(0.5f, 0.8f - i * 0.03f, open = true))?.let { gestures += it }; t += 33 }
            for (i in 0..10) { d.update(t, hand(0.5f, 0.5f + i * 0.03f, open = true))?.let { gestures += it }; t += 33 }
        }
        assertEquals(listOf(Gesture.SWIPE_UP, Gesture.SWIPE_UP), gestures)
    }

    @Test
    fun raisingTheHandIntoViewIsNoSwipe() {
        val d = GestureDetector()
        // The hand appears and keeps rising for 0.2 s, then stops
        for (i in 0..6) assertNull(d.update(i * 33L, hand(0.5f, 0.9f - i * 0.06f, open = true)))
    }

    @Test
    fun aSlantedMoveIsNeitherSwipeNorScroll() {
        val d = GestureDetector()
        repeat(10) { d.update(it * 33L, hand(0.3f, 0.7f, open = false)) }
        // 0.3 across, 0.15 up: twice as much sideways, but not 2.5 times
        for (i in 0..10) assertNull(d.update(330 + i * 33L, hand(0.3f + i * 0.03f, 0.7f - i * 0.015f, open = false)))
    }
}
