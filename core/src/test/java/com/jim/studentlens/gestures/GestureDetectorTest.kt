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
    fun recognisesAnOpenHandAndAFist() {
        assertTrue(GestureDetector.isOpenPalm(hand(0.5f, 0.5f, open = true)))
        assertFalse(GestureDetector.isOpenPalm(hand(0.5f, 0.5f, open = false)))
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

    @Test
    fun anOpenPalmHeldStillFiresOnce() {
        val d = GestureDetector()
        val gestures = mutableListOf<Gesture>()
        for (i in 0..60) d.update(i * 33L, hand(0.5f, 0.5f, open = true))?.let { gestures += it } // 2 s
        assertEquals(listOf(Gesture.OPEN_PALM), gestures)
    }

    @Test
    fun anOpenPalmFiresAgainAfterTheHandLeaves() {
        val d = GestureDetector()
        val gestures = mutableListOf<Gesture>()
        var t = 0L
        repeat(30) { d.update(t, hand(0.5f, 0.5f, open = true))?.let { gestures += it }; t += 33 }
        repeat(10) { d.update(t, null); t += 33 }
        repeat(30) { d.update(t, hand(0.5f, 0.5f, open = true))?.let { gestures += it }; t += 33 }
        assertEquals(listOf(Gesture.OPEN_PALM, Gesture.OPEN_PALM), gestures)
    }

    @Test
    fun aShortOpenPalmIsNothing() {
        val d = GestureDetector()
        for (i in 0..10) assertNull(d.update(i * 33L, hand(0.5f, 0.5f, open = true))) // 330 ms
    }
}
