package com.jim.studentlens.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.TextureView
import com.herohan.uvcapp.CameraException
import com.herohan.uvcapp.CameraHelper
import com.herohan.uvcapp.ICameraHelper
import com.serenegiant.usb.IFrameCallback
import com.serenegiant.usb.Size
import com.serenegiant.usb.UVCCamera
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import kotlin.math.max

/**
 * The Rokid glasses' camera, read directly over USB.
 *
 * Android does detect the glasses' camera, but Samsung's camera system does not
 * offer it to apps, and it streams video with isochronous USB transfers, which
 * Android's Java USB API cannot read. So the UVCAndroid library (libusb/libuvc)
 * talks to it. Android asks once for permission to use the USB device.
 *
 * Frames are handed on like CameraX does with KEEP_ONLY_LATEST: while one frame
 * is being processed, new ones are dropped, so results never lag behind.
 * The live image is shown in [preview], cropped to fill it like PreviewView.
 *
 * Snapshots ([takeSnapshot]): the camera is switched to its full resolution
 * (3264x2448) for one picture and then back to the live size. Live frames
 * pause for that moment (about a second).
 */
class GlassesUsbCamera(
    private val context: Context,
    private val preview: TextureView,
) {
    /** Reports problems, e.g. permission refused. Called on the main thread. */
    var onError: ((String) -> Unit)? = null

    private var helper: CameraHelper? = null
    private var onFrame: ((CameraFrame) -> Unit)? = null
    private var selected = false

    @Volatile private var frameWidth = 0
    @Volatile private var frameHeight = 0
    @Volatile private var busy = false
    /** Reused for every frame (only one is processed at a time) to avoid 5 MB of garbage per frame. */
    private var bitmap: Bitmap? = null
    private var sizeWarned = false
    private val main = Handler(Looper.getMainLooper())
    /** Sizes the camera offers, and the one used for live frames. */
    private var sizes: List<Size> = emptyList()
    private var liveSize: Size? = null
    /** Set while a snapshot is being taken: receives the full-resolution picture. */
    @Volatile private var snapshotTarget: ((Bitmap?) -> Unit)? = null
    @Volatile private var snapshotSkip = 0
    private val processExecutor: ExecutorService = Executors.newSingleThreadExecutor()

    /** True when a USB video device (the glasses' camera) is plugged in. */
    fun isPluggedIn(): Boolean = findCamera() != null

    /** Call on the main thread. */
    fun start(onFrame: (CameraFrame) -> Unit) {
        if (helper != null) return
        this.onFrame = onFrame
        selected = false
        val h = CameraHelper()
        helper = h
        h.setStateCallback(stateCallback)
        // Already plugged in: no attach event will come, so pick it now
        findCamera()?.let { select(it) }
    }

    /** Stops the camera for good, including the processing thread. Call on the main thread. */
    fun release() {
        stop()
        processExecutor.shutdown()
    }

    /** Stops the camera; [start] may be called again (e.g. when switching back to it). Call on the main thread. */
    fun stop() {
        val h = helper ?: return
        helper = null
        onFrame = null
        try {
            h.stopPreview()
            h.closeCamera()
        } catch (e: Exception) {
            Log.w(TAG, "Closing glasses camera", e)
        }
        h.release()
        Log.i(TAG, "Glasses camera stopped")
    }

    private fun select(device: UsbDevice) {
        if (selected) return
        selected = true
        Log.i(TAG, "Selecting glasses camera ${device.productName} (asks for USB permission the first time)")
        helper?.selectDevice(device)
    }

    private val stateCallback = object : ICameraHelper.StateCallback {
        override fun onAttach(device: UsbDevice) {
            if (isVideoDevice(device)) select(device)
        }

        override fun onDeviceOpen(device: UsbDevice, isFirstOpen: Boolean) {
            helper?.openCamera()
        }

        override fun onCameraOpen(device: UsbDevice) {
            val h = helper ?: return
            // The size given to openCamera() is ignored; it only takes effect this way
            val sizes = h.supportedSizeList
            Log.i(TAG, "Glasses camera sizes: $sizes")
            this@GlassesUsbCamera.sizes = sizes.orEmpty()
            val picked = pickSize(sizes)
            liveSize = picked
            picked?.let { h.setPreviewSize(it) }
            h.startPreview()
            // getPreviewSize() keeps reporting the old size after setPreviewSize(), so trust our pick
            val size = picked ?: h.previewSize
            frameWidth = size.width
            frameHeight = size.height
            Log.i(TAG, "Glasses camera started: ${size.width}x${size.height} @${size.fps}fps type=${size.type}")
            h.setFrameCallback(frameCallback, UVCCamera.PIXEL_FORMAT_RGBX)
            preview.surfaceTexture?.let { h.addSurface(it, false) }
            preview.surfaceTextureListener = surfaceListener
            preview.post { fitPreview() }
        }

        override fun onCameraClose(device: UsbDevice) {
            preview.surfaceTexture?.let { helper?.removeSurface(it) }
        }

        override fun onDeviceClose(device: UsbDevice) = Unit

        override fun onDetach(device: UsbDevice) {
            Log.i(TAG, "Glasses camera unplugged")
            selected = false
            onError?.invoke("Glasses camera unplugged")
        }

        override fun onCancel(device: UsbDevice) {
            selected = false
            onError?.invoke("USB permission refused – choose the glasses camera again to retry")
        }

        override fun onError(device: UsbDevice?, e: CameraException?) {
            Log.e(TAG, "Glasses camera error", e)
            onError?.invoke("Glasses camera error: ${e?.message}")
        }
    }

    private val frameCallback = IFrameCallback { buffer -> onUsbFrame(buffer) }

    /**
     * Takes one picture at the camera's full resolution and switches back to the
     * live size. [onDone] gets the picture (a new bitmap, the caller's to keep),
     * or null if it failed; it is called on a background thread. Call on the main thread.
     */
    fun takeSnapshot(onDone: (Bitmap?) -> Unit) {
        val h = helper
        val full = sizes.filter { it.type == UVC_FRAME_MJPEG }.ifEmpty { sizes }.maxByOrNull { it.width * it.height }
        val live = liveSize
        if (h == null || full == null || live == null || snapshotTarget != null) {
            onDone(null)
            return
        }
        snapshotTarget = onDone
        // The first frames after switching can be half-exposed or from the old setting
        snapshotSkip = SNAPSHOT_SKIP_FRAMES
        if (!switchTo(h, full)) {
            snapshotTarget = null
            switchTo(h, live)
            onDone(null)
            return
        }
        main.postDelayed({
            // No picture in time: give up and go back to live frames
            val pending = snapshotTarget ?: return@postDelayed
            snapshotTarget = null
            Log.w(TAG, "Glasses snapshot timed out")
            helper?.let { switchTo(it, live) }
            pending(null)
        }, SNAPSHOT_TIMEOUT_MS)
    }

    /** Restarts the stream at [size]. Call on the main thread. */
    private fun switchTo(h: CameraHelper, size: Size): Boolean = try {
        h.stopPreview()
        h.setPreviewSize(size)
        frameWidth = size.width
        frameHeight = size.height
        h.startPreview()
        h.setFrameCallback(frameCallback, UVCCamera.PIXEL_FORMAT_RGBX)
        Log.i(TAG, "Glasses camera now ${size.width}x${size.height}")
        true
    } catch (e: Exception) {
        Log.e(TAG, "Could not switch the glasses camera to ${size.width}x${size.height}", e)
        false
    }

    /** Called on the library's thread with RGBX bytes; copied before it returns. */
    private fun onUsbFrame(buffer: ByteBuffer) {
        val w = frameWidth
        val h = frameHeight
        if (w == 0 || h == 0) return
        val expected = w * h * 4
        // Around a size switch, frames of the old size can still arrive: skip them
        if (buffer.capacity() < expected || buffer.capacity() > expected * 2) {
            if (!sizeWarned && snapshotTarget == null) Log.e(TAG, "Glasses frame is ${buffer.capacity()} bytes, expected ${w}x$h RGBX – skipping frames")
            sizeWarned = true
            return
        }
        snapshotTarget?.let { target ->
            if (snapshotSkip-- > 0) return
            snapshotTarget = null
            val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            buffer.rewind()
            picture.copyPixelsFromBuffer(buffer)
            // Drop frames until the camera is back at the live size (switchTo sets it)
            frameWidth = 0
            frameHeight = 0
            main.post { helper?.let { hp -> liveSize?.let { switchTo(hp, it) } } }
            processExecutor.execute { target(picture) }
            return
        }
        val target = onFrame ?: return
        if (busy) return

        val reused = bitmap?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap = it }
        buffer.rewind()
        reused.copyPixelsFromBuffer(buffer) // RGBX bytes match ARGB_8888's memory layout
        val frame = CameraFrame(reused, SystemClock.elapsedRealtimeNanos())

        busy = true
        try {
            processExecutor.execute {
                try {
                    target(frame)
                } finally {
                    busy = false
                }
            }
        } catch (e: RejectedExecutionException) {
            // A last frame arriving while the app closes (release() has stopped the thread)
            busy = false
        }
    }

    private val surfaceListener = object : TextureView.SurfaceTextureListener {
        override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
            helper?.addSurface(surface, false)
            fitPreview()
        }
        override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) = fitPreview()
        override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            helper?.removeSurface(surface)
            return true
        }
        override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
    }

    /**
     * Shows the whole camera image, fitted inside the view (bars above and below on
     * an upright phone). Filling the view instead cropped the wide image to its middle
     * third and blew that up: about 440 of 1280 pixels across – grainy.
     * FaceOverlayView maps boxes the same way (its fit mode, see PhoneScreen.setFit).
     */
    private fun fitPreview() {
        val vw = preview.width.toFloat()
        val vh = preview.height.toFloat()
        if (vw == 0f || vh == 0f || frameWidth == 0) return
        val scale = minOf(vw / frameWidth, vh / frameHeight)
        preview.setTransform(Matrix().apply {
            setScale(frameWidth * scale / vw, frameHeight * scale / vh, vw / 2f, vh / 2f)
        })
    }

    /**
     * Left alone, the camera opens at its full 3264x2448, which makes every frame
     * about 3x slower to process. [PREFERRED_WIDTH]x[PREFERRED_HEIGHT] keeps the
     * full 4:3 field of view with plenty of detail for faces. MJPEG is preferred
     * because the camera only manages a few frames per second uncompressed.
     */
    private fun pickSize(sizes: List<Size>?): Size? {
        if (sizes.isNullOrEmpty()) return null
        val mjpeg = sizes.filter { it.type == UVC_FRAME_MJPEG }.ifEmpty { sizes }
        return mjpeg.firstOrNull { it.width == PREFERRED_WIDTH && it.height == PREFERRED_HEIGHT }
            ?: mjpeg.filter { it.width <= PREFERRED_WIDTH }.maxByOrNull { it.width * it.height }
    }

    private fun findCamera(): UsbDevice? =
        context.getSystemService(UsbManager::class.java).deviceList.values.firstOrNull(::isVideoDevice)

    private fun isVideoDevice(device: UsbDevice): Boolean =
        (0 until device.interfaceCount).any { device.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_VIDEO }

    private companion object {
        const val TAG = "StudentLens"
        const val PREFERRED_WIDTH = 1280
        const val PREFERRED_HEIGHT = 960
        /** UVC descriptor subtype of MJPEG frames, as reported in Size.type (5 = uncompressed). */
        const val UVC_FRAME_MJPEG = 7
        const val SNAPSHOT_SKIP_FRAMES = 3
        const val SNAPSHOT_TIMEOUT_MS = 5000L
    }
}
