package com.jim.studentlens.recognition

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jim.studentlens.RecognitionConfig
import com.jim.studentlens.camera.CameraFrame
import com.jim.studentlens.camera.CameraSource
import com.jim.studentlens.display.DebugInfo
import com.jim.studentlens.display.Display
import com.jim.studentlens.enrolment.CaptureOutcome
import com.jim.studentlens.enrolment.SinglePhotoEnrolment
import com.jim.studentlens.students.EnrolmentSource
import com.jim.studentlens.students.Student
import com.jim.studentlens.students.StudentDetails
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Closing the app must never let a frame use the face model after it was closed. */
@RunWith(AndroidJUnit4::class)
class RecognitionPipelineStopTest {

    private class FakeCamera : CameraSource {
        var onFrame: ((CameraFrame) -> Unit)? = null
        override fun start(onFrame: (CameraFrame) -> Unit) { this.onFrame = onFrame }
        override fun stop() = Unit
    }

    /** Holds the first detection until [release] is opened; notes any use after close(). */
    private class SlowMatcher : FaceMatcher {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        @Volatile var closed = false
        @Volatile var detections = 0
        @Volatile var usedAfterClose = false

        override val modelId = "test-model"
        override fun detectFaces(frame: CameraFrame, photo: Boolean): List<FaceResult> {
            if (closed) usedAfterClose = true
            detections++
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            return emptyList()
        }
        override fun createTemplate(frame: CameraFrame, face: FaceResult) = FloatArray(128)
        override fun close() { closed = true }
    }

    private object NoDisplay : Display {
        override fun showFaces(faces: List<TrackedFace>, primary: TrackedFace?, frameWidth: Int, frameHeight: Int) = Unit
        override fun showCard(student: Student?) = Unit
        override fun showDebug(info: DebugInfo) = Unit
    }

    private val frame = CameraFrame(Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888), 0)

    @Test
    fun stopWaitsForTheFrameInProgressAndNothingRunsAfterwards() {
        val camera = FakeCamera()
        val matcher = SlowMatcher()
        val pipeline = RecognitionPipeline(camera, matcher, NoDisplay, RecognitionConfig())
        pipeline.start()

        val frameThread = thread { camera.onFrame!!(frame) }
        assertTrue(matcher.entered.await(5, TimeUnit.SECONDS)) // a frame is being processed

        val stopThread = thread { pipeline.stop() }
        Thread.sleep(200)
        assertFalse("the model must not close while a frame uses it", matcher.closed)

        matcher.release.countDown() // the frame finishes
        frameThread.join(5000)
        stopThread.join(5000)
        assertTrue(matcher.closed)

        // Frames and photos arriving after stop() are ignored
        camera.onFrame!!(frame)
        val outcome = pipeline.tryStillImage(frame, SinglePhotoEnrolment(
            StudentDetails("Anna", "IT-21", 2), EnrolmentSource.GALLERY_PHOTO, RecognitionConfig()))
        assertTrue(outcome is CaptureOutcome.Rejected)
        assertEquals(1, matcher.detections)
        assertFalse(matcher.usedAfterClose)

        pipeline.stop() // stopping twice is harmless
    }
}
