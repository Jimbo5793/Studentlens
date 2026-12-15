package com.jim.studentlens.gestures

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.jim.studentlens.camera.CameraFrame
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Hand gestures seen by the camera (the glasses camera looks where the teacher
 * looks, so a hand raised in front of it is in view).
 *
 *  - Finding the hand: Google MediaPipe's hand landmarker, an existing model
 *    (assets/hand_landmarker.task, float16 v1) – 21 points per hand.
 *  - Turning points into gestures: our own rules (GestureDetector in core).
 *
 * Runs only while a mode wants gestures ([enabled]), on its own thread, on a
 * small copy of the camera frame – it never slows face recognition down: if the
 * previous frame is still being processed, the new one is skipped.
 */
class HandGestures(private val context: Context) {

    /** Called on the main thread. */
    var onGesture: ((Gesture) -> Unit)? = null

    @Volatile
    var enabled = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) executor.execute { close() }
        }

    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val detector = GestureDetector()
    private var landmarker: HandLandmarker? = null
    private var lastTimestampMs = 0L
    @Volatile private var busy = false
    private var failed = false

    /** Called on the camera thread with every frame. */
    fun onFrame(frame: CameraFrame) {
        if (!enabled || busy || failed) return
        // The camera reuses its bitmap for the next frame, so copy (small) right now
        val scale = INPUT_WIDTH.toFloat() / frame.width
        val small = Bitmap.createScaledBitmap(frame.bitmap, INPUT_WIDTH, (frame.height * scale).toInt(), true)
        busy = true
        try {
            executor.execute {
                try {
                    process(small)
                } finally {
                    busy = false
                }
            }
        } catch (e: RejectedExecutionException) {
            busy = false
        }
    }

    fun release() {
        enabled = false
        executor.execute { close() }
        executor.shutdown()
    }

    private fun process(bitmap: Bitmap) {
        val lm = landmarker ?: create() ?: return
        // MediaPipe's video mode needs strictly increasing timestamps
        val now = SystemClock.elapsedRealtime().coerceAtLeast(lastTimestampMs + 1)
        lastTimestampMs = now
        val result = lm.detectForVideo(BitmapImageBuilder(bitmap).build(), now)
        val hand = result.landmarks().firstOrNull()?.map { HandPoint(it.x(), it.y()) }
        detector.update(now, hand)?.let { g -> main.post { onGesture?.invoke(g) } }
    }

    private fun create(): HandLandmarker? = try {
        val options = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(BaseOptions.builder().setModelAssetPath(MODEL).setDelegate(Delegate.CPU).build())
            .setRunningMode(RunningMode.VIDEO)
            .setNumHands(1)
            .setMinHandDetectionConfidence(0.5f)
            .setMinHandPresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .build()
        HandLandmarker.createFromOptions(context, options).also {
            landmarker = it
            Log.i(TAG, "Hand landmarker started")
        }
    } catch (e: Exception) {
        Log.e(TAG, "Hand landmarker could not start", e)
        failed = true
        null
    }

    private fun close() {
        landmarker?.close()
        landmarker = null
        detector.update(0, null)
    }

    private companion object {
        const val TAG = "StudentLens"
        const val MODEL = "hand_landmarker.task"
        /** Hands are big in the picture; this width is plenty and keeps it fast. */
        const val INPUT_WIDTH = 480
    }
}
