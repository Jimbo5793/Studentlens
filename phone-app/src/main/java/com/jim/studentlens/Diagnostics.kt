package com.jim.studentlens

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.display.DisplayManager
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Records what the phone sees of the glasses – screens, cameras, USB devices –
 * whenever any of them changes. Written to logcat and to a file, because while
 * the glasses are plugged in the phone cannot be connected to a computer:
 *   adb pull /sdcard/Android/data/com.jim.studentlens/files/diagnostics.log
 */
class Diagnostics(private val context: Context) {

    private val file = File(context.getExternalFilesDir(null), "diagnostics.log")
    private val handler = Handler(Looper.getMainLooper())
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val usbManager = context.getSystemService(UsbManager::class.java)

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = snapshot("display $displayId added")
        override fun onDisplayRemoved(displayId: Int) = snapshot("display $displayId removed")
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    private val cameraCallback = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(cameraId: String) = log("camera $cameraId available")
        override fun onCameraUnavailable(cameraId: String) = log("camera $cameraId unavailable (in use or removed)")
    }

    fun start() {
        log("===== app started =====")
        snapshot("start")
        displayManager.registerDisplayListener(displayListener, handler)
        cameraManager.registerAvailabilityCallback(cameraCallback, handler)
    }

    fun stop() {
        displayManager.unregisterDisplayListener(displayListener)
        cameraManager.unregisterAvailabilityCallback(cameraCallback)
    }

    /** Anything else worth recording, e.g. from the camera code. */
    fun log(message: String) {
        Log.i(TAG, "[diag] $message")
        try {
            file.appendText("${TIME.format(Date())} $message\n")
        } catch (e: Exception) {
            Log.w(TAG, "Could not write diagnostics file", e)
        }
    }

    fun snapshot(reason: String) {
        log("--- snapshot: $reason ---")
        for (d in displayManager.displays) {
            val presentation = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).any { it.displayId == d.displayId }
            log("display ${d.displayId} '${d.name}' ${d.mode.physicalWidth}x${d.mode.physicalHeight} " +
                "@${d.mode.refreshRate}Hz flags=0x${Integer.toHexString(d.flags)} presentation=$presentation")
        }
        try {
            for (id in cameraManager.cameraIdList) {
                val c = cameraManager.getCameraCharacteristics(id)
                val facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                    CameraCharacteristics.LENS_FACING_BACK -> "back"
                    CameraCharacteristics.LENS_FACING_FRONT -> "front"
                    CameraCharacteristics.LENS_FACING_EXTERNAL -> "EXTERNAL"
                    else -> "?"
                }
                log("camera $id facing=$facing orientation=${c.get(CameraCharacteristics.SENSOR_ORIENTATION)}")
            }
        } catch (e: Exception) {
            log("camera list failed: $e")
        }
        for (u in usbManager.deviceList.values) {
            log("usb ${"%04x:%04x".format(u.vendorId, u.productId)} '${u.manufacturerName}' '${u.productName}' " +
                "class=${u.deviceClass} interfaces=${(0 until u.interfaceCount).map { u.getInterface(it).interfaceClass }}")
        }
    }

    private companion object {
        const val TAG = "StudentLens"
        val TIME = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    }
}
