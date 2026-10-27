package com.jim.studentlens.recognition

import android.content.Context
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

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            // Ignore faces smaller than 10% of the image width (too far away to recognise)
            .setMinFaceSize(0.1f)
            .build()
    )

    private val embedder = MobileFaceNetEmbedder(context)

    override fun detectFaces(frame: CameraFrame): List<FaceResult> {
        val image = InputImage.fromBitmap(frame.bitmap, 0) // bitmap is already upright
        // ML Kit is asynchronous; we are on the camera's background thread, so we
        // simply wait for the answer. This keeps the pipeline easy to follow.
        val faces = Tasks.await(detector.process(image))
        return faces.map {
            FaceResult(
                box = it.boundingBox,
                yawDegrees = it.headEulerAngleY,
                pitchDegrees = it.headEulerAngleX,
            )
        }
    }

    override fun createTemplate(frame: CameraFrame, face: FaceResult): FloatArray {
        val crop = FaceCropper.cropSquare(frame.bitmap, face.box, MobileFaceNetEmbedder.INPUT_SIZE)
        return embedder.embed(crop)
    }

    override fun close() {
        detector.close()
        embedder.close()
    }
}
