package com.jim.studentlens.recognition

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Random

/**
 * Facts about the model the app relies on. They explain why there is no flip
 * test and no mirrored enrolment template: the model is already mirror-symmetric.
 */
@RunWith(AndroidJUnit4::class)
class MobileFaceNetEmbedderTest {

    private val embedder = MobileFaceNetEmbedder(InstrumentationRegistry.getInstrumentation().targetContext)

    @After
    fun tearDown() = embedder.close()

    /** Random pixels: a picture with nothing symmetric about it. */
    private fun random(seed: Long): Bitmap {
        val r = Random(seed)
        return Bitmap.createBitmap(IntArray(112 * 112) { r.nextInt() or Color.BLACK }, 112, 112, Bitmap.Config.ARGB_8888)
    }

    private fun Bitmap.transformed(m: Matrix) = Bitmap.createBitmap(this, 0, 0, width, height, m, false)

    @Test
    fun templatesAreNormalised() {
        val t = embedder.embed(random(1))
        assertEquals(MobileFaceNetEmbedder.EMBEDDING_SIZE, t.size)
        assertEquals(1f, cosineSimilarity(t, t), 1e-4f)
    }

    @Test
    fun aMirroredFaceGivesTheSameTemplate() {
        val a = random(1)
        val mirrored = a.transformed(Matrix().apply { preScale(-1f, 1f) })
        assertEquals(1f, cosineSimilarity(embedder.embed(a), embedder.embed(mirrored)), 1e-4f)
    }

    @Test
    fun otherChangesDoChangeTheTemplate() {
        val a = random(1)
        val ea = embedder.embed(a)
        val upsideDown = a.transformed(Matrix().apply { preScale(1f, -1f) })
        assertTrue(cosineSimilarity(ea, embedder.embed(upsideDown)) < 0.99f)
        assertTrue(cosineSimilarity(ea, embedder.embed(random(2))) < 0.99f)
    }
}
