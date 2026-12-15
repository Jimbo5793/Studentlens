package com.jim.studentlens.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import android.view.TextureView
import android.view.View
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * CameraSource for the phone app: the phone's own cameras via CameraX, or the
 * Rokid glasses' camera via [GlassesUsbCamera].
 *
 * Two CameraX "use cases" run together:
 *  - Preview:       streams the image to the on-screen PreviewView
 *  - ImageAnalysis: hands us frames to run face detection on
 * Both use the same 4:3 aspect ratio so that face boxes found in the analysis
 * frame line up with what is shown in the preview.
 *
 * CameraX is tied to [lifecycleOwner] (the Activity): it pauses the camera
 * automatically when the app goes to the background and resumes it after.
 *
 * A third use case, ImageCapture, takes full-resolution snapshots ([takeSnapshot]).
 *
 * [choice] picks the camera: the phone's back camera (the default), its
 * front camera (e.g. to enrol yourself), or the glasses' camera while they
 * are plugged in. Its live image goes to [glassesPreview] instead of
 * [previewView]. This is phone-only, so it is not part of the CameraSource
 * interface.
 */
class PhoneCamera(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val glassesPreview: TextureView,
) : CameraSource {

    enum class Choice(val label: String) {
        BACK("Phone – back camera"),
        FRONT("Phone – front camera"),
        GLASSES("Rokid glasses camera"),
    }

    var choice = Choice.BACK
        private set

    /** Reports problems such as "glasses camera not found". Called on the main thread. */
    var onError: ((String) -> Unit)? = null

    private var cameraProvider: ProcessCameraProvider? = null
    private val glassesCamera = GlassesUsbCamera(context, glassesPreview).apply {
        onError = { message -> this@PhoneCamera.onError?.invoke(message) }
    }
    private var onFrame: ((CameraFrame) -> Unit)? = null
    private var imageCapture: ImageCapture? = null
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    override fun start(onFrame: (CameraFrame) -> Unit) {
        this.onFrame = onFrame
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            applyChoice()
        }, ContextCompat.getMainExecutor(context))
    }

    /** Stops both cameras for good and their processing threads (the app is closing). */
    override fun stop() {
        cameraProvider?.unbindAll()
        glassesCamera.release()
        analysisExecutor.shutdown()
        Log.i(TAG, "Camera stopped")
    }

    /** Call on the main thread. */
    fun select(choice: Choice) {
        this.choice = choice
        applyChoice()
    }

    /**
     * A full-resolution picture from whichever camera is in use (for snapshot
     * attendance). [onDone] gets it upright, or null if it failed, on a
     * background thread. Call on the main thread.
     */
    fun takeSnapshot(onDone: (CameraFrame?) -> Unit) {
        if (choice == Choice.GLASSES) {
            glassesCamera.takeSnapshot { bitmap -> onDone(bitmap?.let { CameraFrame(it, System.nanoTime()) }) }
            return
        }
        val capture = imageCapture ?: return onDone(null)
        capture.takePicture(analysisExecutor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    onDone(CameraFrame(uprightBitmap(image), image.imageInfo.timestamp))
                } finally {
                    image.close()
                }
            }

            override fun onError(exception: ImageCaptureException) {
                Log.e(TAG, "Snapshot failed", exception)
                onDone(null)
            }
        })
    }

    /** For diagnostics: the lens facing of every camera CameraX knows about. */
    fun describeCameras(): String =
        cameraProvider?.availableCameraInfos?.map { it.lensFacing }?.toString() ?: "(camera not started)"

    /** True when the glasses are plugged in (their camera shows up as a USB video device). */
    fun hasGlassesCamera(): Boolean = glassesCamera.isPluggedIn()

    /** Runs only the chosen camera. Waits until [start] has been called and CameraX is ready. */
    private fun applyChoice() {
        val provider = cameraProvider ?: return
        val frames = onFrame ?: return
        val glasses = choice == Choice.GLASSES
        previewView.visibility = if (glasses) View.INVISIBLE else View.VISIBLE
        glassesPreview.visibility = if (glasses) View.VISIBLE else View.GONE

        if (!glasses) {
            glassesCamera.stop()
            bindUseCases(provider)
            return
        }
        provider.unbindAll()
        imageCapture = null
        if (glassesCamera.isPluggedIn()) {
            glassesCamera.start(frames)
        } else {
            onError?.invoke("Glasses camera not found – are the glasses plugged in?")
        }
    }

    private fun bindUseCases(provider: ProcessCameraProvider) {

        val sameAspectRatio = ResolutionSelector.Builder()
            .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
            .build()

        val preview = Preview.Builder()
            .setResolutionSelector(sameAspectRatio)
            .build()
        preview.surfaceProvider = previewView.surfaceProvider

        val analysis = ImageAnalysis.Builder()
            .setResolutionSelector(sameAspectRatio)
            // Drop old frames while we are busy instead of queueing them
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
        analysis.setAnalyzer(analysisExecutor) { image ->
            try {
                onFrame?.invoke(CameraFrame(uprightBitmap(image), image.imageInfo.timestamp))
            } finally {
                image.close() // tells CameraX we are ready for the next frame
            }
        }

        // Snapshots: the highest resolution the camera offers, same 4:3 view
        val capture = ImageCapture.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(ResolutionStrategy.HIGHEST_AVAILABLE_STRATEGY)
                    .build()
            )
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
            .build()

        val selector = if (choice == Choice.FRONT) CameraSelector.DEFAULT_FRONT_CAMERA
        else CameraSelector.DEFAULT_BACK_CAMERA

        try {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis, capture)
            imageCapture = capture
            Log.i(TAG, "Camera started ($choice), analysis size ${analysis.resolutionInfo?.resolution}")
        } catch (e: Exception) {
            Log.e(TAG, "Could not start camera", e)
        }
    }

    /** The sensor delivers images sideways; rotate so faces are upright. */
    private fun uprightBitmap(image: ImageProxy): Bitmap {
        val raw = image.toBitmap()
        val rotation = image.imageInfo.rotationDegrees
        if (rotation == 0) return raw
        val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
        return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
    }

    private companion object {
        const val TAG = "StudentLens"
    }
}
