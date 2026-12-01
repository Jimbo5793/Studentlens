package com.jim.studentlens.recognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.jim.studentlens.camera.CameraFrame

/**
 * FaceMatcher built from open/free components:
 *  - detection: ML Kit's bundled face detector
 *  - template:  MobileFaceNet (see [MobileFaceNetEmbedder])
 */
class OpenSourceMatcher(context: Context) : FaceMatcher {

    override val modelId = MobileFaceNetEmbedder.MODEL_ID

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            // Ignore faces smaller than 10% of the image width (too far away to recognise)
            .setMinFaceSize(0.1f)
            // Gives each face an id that stays the same while it is followed from frame to frame
            .enableTracking()
            .build()
    )

    private val embedder = MobileFaceNetEmbedder(context)

    /** The shrunk copy for detection, reused while the frame size stays the same. */
    private var small: Bitmap? = null
    private val smallPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /**
     * Large frames (the glasses camera, gallery photos) are shrunk to at most
     * [DETECT_MAX_WIDTH] wide for detection – finding faces needs far less
     * detail than recognising them, and this roughly halves detection time.
     * Boxes are scaled back, so templates are still cut from the full image.
     * The shrunk copy is drawn into one reused bitmap rather than a new one per frame.
     */
    override fun detectFaces(frame: CameraFrame): List<FaceResult> {
        val scale = if (frame.width > DETECT_MAX_WIDTH) DETECT_MAX_WIDTH.toFloat() / frame.width else 1f
        val bitmap = if (scale < 1f) shrink(frame.bitmap, scale) else frame.bitmap
        val image = InputImage.fromBitmap(bitmap, 0) // bitmap is already upright
        // ML Kit is asynchronous; we are on the camera's background thread, so we
        // simply wait for the answer. This keeps the pipeline easy to follow.
        val faces = Tasks.await(detector.process(image))
        return faces.map {
            val b = it.boundingBox
            FaceResult(
                box = Rect((b.left / scale).toInt(), (b.top / scale).toInt(), (b.right / scale).toInt(), (b.bottom / scale).toInt()),
                yawDegrees = it.headEulerAngleY,
                pitchDegrees = it.headEulerAngleX,
                rollDegrees = it.headEulerAngleZ,
                trackingId = it.trackingId,
            )
        }
    }

    private fun shrink(source: Bitmap, scale: Float): Bitmap {
        val w = DETECT_MAX_WIDTH
        val h = (source.height * scale).toInt()
        val target = small?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { small = it }
        Canvas(target).drawBitmap(source, Matrix().apply { setScale(scale, scale) }, smallPaint)
        return target
    }

    override fun createTemplate(frame: CameraFrame, face: FaceResult): FloatArray {
        val crop = FaceCropper.cropUpright(frame.bitmap, face.box, face.rollDegrees ?: 0f, MobileFaceNetEmbedder.INPUT_SIZE)
        return embedder.embed(crop)
    }

    override fun close() {
        detector.close()
        embedder.close()
    }

    private companion object {
        const val DETECT_MAX_WIDTH = 640
    }
}
