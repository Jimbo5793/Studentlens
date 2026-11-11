package com.jim.studentlens.enrolment

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import kotlin.math.max

/**
 * Loads a photo picked from the gallery as an upright Bitmap we can read pixels from.
 *
 *  - Large photos are scaled down so the longer side is at most [maxSide]
 *    pixels: plenty for a face, and much faster to process.
 *  - ImageDecoder (Android 9+) applies the EXIF rotation, so phone photos come
 *    out upright. On Android 8 the fallback does not; fine for a prototype.
 *  - "Software" memory is requested because the default (GPU) bitmaps cannot be
 *    read pixel by pixel, which the model input needs.
 */
object PhotoLoader {

    fun load(context: Context, uri: Uri, maxSide: Int = 1280): Bitmap {
        val bitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = maxSide.toFloat() / max(info.size.width, info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
                }
            }
        } else {
            context.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                ?: error("Could not decode image")
        }
        // The model input code expects standard 8-bit-per-channel pixels
        return if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap else bitmap.copy(Bitmap.Config.ARGB_8888, false)
    }
}
