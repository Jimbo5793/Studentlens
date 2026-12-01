package com.jim.studentlens.recognition

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.recognition.TestData.face
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith

/** Frame is 1000x1000, so the crosshair is at (500, 500). */
@RunWith(AndroidJUnit4::class)
class FaceSelectorTest {

    private val config = RecognitionConfig() // crosshairSwitchMargin = 0.5

    private fun pick(faces: List<FaceResult>, preferred: Int? = null) =
        FaceSelector.pickPrimary(faces, 1000, 1000, config, preferred)

    @Test
    fun noFacesNoPrimary() {
        assertNull(pick(emptyList()))
    }

    @Test
    fun faceUnderTheCrosshairWins() {
        val under = face(450, 450, 550, 550, 1)
        val other = face(0, 0, 100, 100, 2)
        assertSame(under, pick(listOf(other, under)))
    }

    @Test
    fun closestEdgeWinsWhenNoFaceIsUnderTheCrosshair() {
        val near = face(560, 450, 660, 550, 1) // 60 px away
        val far = face(100, 450, 300, 550, 2)  // 200 px away
        assertSame(near, pick(listOf(far, near)))
    }

    @Test
    fun bigFaceNearbyBeatsSmallFaceWithCloserCentre() {
        val big = face(520, 200, 920, 600, 1)   // edge 20 px away, centre far
        val small = face(440, 560, 470, 590, 2) // edge ~67 px away, centre closer
        assertSame(big, pick(listOf(small, big)))
    }

    @Test
    fun followedFaceStaysUnlessTheOtherIsClearlyCloser() {
        val followed = face(560, 450, 660, 550, 1) // 60 px away, 100 wide
        val other = face(300, 450, 480, 550, 2)    // 20 px away: closer, but only by 40 < 50
        assertSame(followed, pick(listOf(followed, other), preferred = 1))
    }

    @Test
    fun followedFaceLosesWhenTheOtherIsCloserByMoreThanHalfItsWidth() {
        val followed = face(600, 450, 700, 550, 1) // 100 px away, 100 wide
        val other = face(300, 450, 480, 550, 2)    // 20 px away: closer by 80 > 50
        assertSame(other, pick(listOf(followed, other), preferred = 1))
    }

    @Test
    fun crosshairOnAnotherFaceAlwaysSwitches() {
        val followed = face(510, 450, 610, 550, 1) // 10 px away
        val under = face(400, 400, 505, 600, 2)    // crosshair on it
        assertSame(under, pick(listOf(followed, under), preferred = 1))
    }
}
