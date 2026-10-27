package com.jim.studentlens.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * CameraSource backed by the phone camera, using CameraX.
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
 * The back camera is the default because it plays the role of the glasses
 * camera, which looks outwards at the student. [switchCamera] toggles to the
 * front camera, e.g. to enrol yourself. This is phone-only, so it is not part
 * of the CameraSource interface.
 */
class PhoneCamera(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
) : CameraSource {

    var useFrontCamera = false
        private set

    private var cameraProvider: ProcessCameraProvider? = null
    private var onFrame: ((CameraFrame) -> Unit)? = null
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    override fun start(onFrame: (CameraFrame) -> Unit) {
        this.onFrame = onFrame
        val providerFuture = ProcessCameraProvider.getInstance(context)
        providerFuture.addListener({
            cameraProvider = providerFuture.get()
            bindUseCases()
        }, ContextCompat.getMainExecutor(context))
    }

    override fun stop() {
        cameraProvider?.unbindAll()
        analysisExecutor.shutdown()
        Log.i(TAG, "Camera stopped")
    }

    fun switchCamera() {
        useFrontCamera = !useFrontCamera
        bindUseCases()
    }

    private fun bindUseCases() {
        val provider = cameraProvider ?: return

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

        val selector = if (useFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA
        else CameraSelector.DEFAULT_BACK_CAMERA

        try {
            provider.unbindAll()
            provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            Log.i(TAG, "Camera started (front=$useFrontCamera), analysis size ${analysis.resolutionInfo?.resolution}")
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
