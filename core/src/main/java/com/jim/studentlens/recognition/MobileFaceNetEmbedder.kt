package com.jim.studentlens.recognition

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.sqrt

/**
 * Runs the pre-trained MobileFaceNet model (Qualcomm AI Hub, float TFLite)
 * on a 112x112 face image and returns a 128-number L2-normalised embedding.
 *
 * Model facts, checked by inspecting mobile_facenet.tflite itself:
 *  - Two inputs, "img1" and "img2", each float32 [1, 3, 112, 112].
 *    (Qualcomm exported it for comparing two faces in one run.)
 *    Layout is channels-first (NCHW): all red values, then green, then blue.
 *    Value range 0..1, i.e. pixel / 255. Colour order: RGB.
 *  - One output "embeddings", float32 [2, 128]: row 0 belongs to img1,
 *    row 1 to img2; each row depends only on its own input, so we feed the
 *    same face to both inputs and read row 0.
 *  - The output does not change when the face is mirrored left-right (measured:
 *    similarity 1.000000 for a picture and its mirror image, but 0.95 for the same
 *    picture shifted by 10 px). The model already combines each face with its mirror
 *    image, so a separate "flip test" or a mirrored enrolment template adds nothing.
 *  - The output is NOT normalised (length ~17), so we L2-normalise it here.
 *    After that, cosine similarity is just the dot product of two templates.
 */
class MobileFaceNetEmbedder(context: Context) {

    private val interpreter = Interpreter(
        loadModel(context, MODEL_FILE),
        Interpreter.Options().setNumThreads(4),
    )

    // Reused for every frame: 3 channels x 112 x 112 floats x 4 bytes each
    private val input: ByteBuffer = ByteBuffer
        .allocateDirect(3 * INPUT_SIZE * INPUT_SIZE * 4)
        .order(ByteOrder.nativeOrder())
    private val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
    private val output = Array(2) { FloatArray(EMBEDDING_SIZE) }

    fun embed(face112: Bitmap): FloatArray {
        require(face112.width == INPUT_SIZE && face112.height == INPUT_SIZE)
        fillInput(face112)
        interpreter.runForMultipleInputsOutputs(arrayOf(input, input), mapOf(0 to output))
        return l2Normalise(output[0].copyOf())
    }

    fun close() = interpreter.close()

    /** Bitmap (interleaved ARGB ints) -> float buffer in NCHW order, range 0..1. */
    private fun fillInput(bitmap: Bitmap) {
        bitmap.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        input.rewind()
        for (p in pixels) input.putFloat(((p shr 16) and 0xFF) / 255f) // R plane
        for (p in pixels) input.putFloat(((p shr 8) and 0xFF) / 255f)  // G plane
        for (p in pixels) input.putFloat((p and 0xFF) / 255f)          // B plane
        input.rewind()
    }

    private fun l2Normalise(v: FloatArray): FloatArray {
        val length = sqrt(v.fold(0f) { sum, x -> sum + x * x })
        if (length > 0f) for (i in v.indices) v[i] /= length
        return v
    }

    /** Memory-maps the model from assets (works because .tflite is stored uncompressed). */
    private fun loadModel(context: Context, fileName: String): MappedByteBuffer {
        context.assets.openFd(fileName).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { channel ->
                return channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
            }
        }
    }

    companion object {
        const val MODEL_FILE = "mobile_facenet.tflite"

        /**
         * Names the templates the app makes: the model file plus how faces are
         * prepared for it (FacePreparation.CURRENT: aligned to 5 landmarks).
         * Templates are only comparable when made the same way, so this changes
         * whenever the model or the face preparation changes.
         */
        const val MODEL_ID = "mobilefacenet-aligned-v1"

        /**
         * Templates of version 0.1 (levelled square crop), including
         * all templates saved before the model id was stored.
         */
        const val LEGACY_MODEL_ID = "mobilefacenet-v1"
        const val INPUT_SIZE = 112
        const val EMBEDDING_SIZE = 128
    }
}
