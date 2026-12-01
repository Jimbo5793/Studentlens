package com.jim.studentlens.recognition

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceLandmark
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.jim.studentlens.accuracy.TemplateRecipe
import com.jim.studentlens.camera.CameraFrame

/**
 * FaceMatcher built from open/free components:
 *  - detection: ML Kit's bundled face detector, with the five landmarks used for alignment
 *  - template:  MobileFaceNet (see [MobileFaceNetEmbedder]), with the face prepared
 *               as [preparation] says (normally FacePreparation.CURRENT)
 */
class OpenSourceMatcher(
    context: Context,
    private val preparation: FacePreparation = FacePreparation.CURRENT,
) : FaceMatcher {

    override val modelId = preparation.modelId

    /** For camera frames: gives each face an id that stays the same while it is followed from frame to frame. */
    private val videoDetector = FaceDetection.getClient(detectorOptions().enableTracking().build())

    /**
     * For single photos (gallery enrolment, the photo-set check): no tracking.
     * The tracking detector remembers faces from earlier frames, so given an
     * unrelated photo it can report "faces" left over from the previous image.
     */
    private val photoDetector = FaceDetection.getClient(detectorOptions().build())

    private fun detectorOptions() = FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
        // Ignore faces smaller than 10% of the image width (too far away to recognise)
        .setMinFaceSize(0.1f)
        // Eyes, nose and mouth corners, to align the face (FaceAligner)
        .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)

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
    override fun detectFaces(frame: CameraFrame, photo: Boolean): List<FaceResult> {
        val scale = if (frame.width > DETECT_MAX_WIDTH) DETECT_MAX_WIDTH.toFloat() / frame.width else 1f
        val bitmap = if (scale < 1f) shrink(frame.bitmap, scale) else frame.bitmap
        val image = InputImage.fromBitmap(bitmap, 0) // bitmap is already upright
        // ML Kit is asynchronous; we are on the camera's background thread, so we
        // simply wait for the answer. This keeps the pipeline easy to follow.
        val faces = Tasks.await((if (photo) photoDetector else videoDetector).process(image))
        return faces.map {
            val b = it.boundingBox
            FaceResult(
                box = Rect((b.left / scale).toInt(), (b.top / scale).toInt(), (b.right / scale).toInt(), (b.bottom / scale).toInt()),
                yawDegrees = it.headEulerAngleY,
                pitchDegrees = it.headEulerAngleX,
                rollDegrees = it.headEulerAngleZ,
                trackingId = it.trackingId,
                landmarks = landmarks(it, scale),
            )
        }
    }

    /**
     * The five points in full-frame pixels (scaled back like the box), or null if
     * one is missing or they are implausible (then the face is cropped without them).
     */
    private fun landmarks(face: Face, scale: Float): FaceLandmarks? {
        fun point(type: Int): Point? = face.getLandmark(type)?.position?.let { Point(it.x / scale, it.y / scale) }
        return FaceLandmarks(
            leftEye = point(FaceLandmark.LEFT_EYE) ?: return null,
            rightEye = point(FaceLandmark.RIGHT_EYE) ?: return null,
            nose = point(FaceLandmark.NOSE_BASE) ?: return null,
            leftMouth = point(FaceLandmark.MOUTH_LEFT) ?: return null,
            rightMouth = point(FaceLandmark.MOUTH_RIGHT) ?: return null,
        ).takeIf { it.isPlausible() }
    }

    private fun shrink(source: Bitmap, scale: Float): Bitmap {
        val w = DETECT_MAX_WIDTH
        val h = (source.height * scale).toInt()
        val target = small?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { small = it }
        Canvas(target).drawBitmap(source, Matrix().apply { setScale(scale, scale) }, smallPaint)
        return target
    }

    override fun createTemplate(frame: CameraFrame, face: FaceResult): FloatArray = template(frame, face, preparation)

    private fun template(frame: CameraFrame, face: FaceResult, how: FacePreparation): FloatArray {
        val size = MobileFaceNetEmbedder.INPUT_SIZE
        val landmarks = face.landmarks
        // Without all five landmarks, fall back to the levelled square crop
        val crop = if (how.aligned && landmarks != null) FaceAligner.align(frame.bitmap, landmarks, size)
        else FaceCropper.cropUpright(frame.bitmap, face.box, face.rollDegrees ?: 0f, size)
        return embedder.embed(crop)
    }

    /** The ways this matcher can make templates, for the photo-set accuracy check. */
    fun recipes(): List<TemplateRecipe> =
        FacePreparation.entries.map { how -> TemplateRecipe(how.modelId) { frame, face -> template(frame, face, how) } }

    override fun close() {
        videoDetector.close()
        photoDetector.close()
        embedder.close()
    }

    private companion object {
        const val DETECT_MAX_WIDTH = 640
    }
}
