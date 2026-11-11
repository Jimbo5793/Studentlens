package com.jim.studentlens.camera

/**
 * Anything that can supply camera images to the app.
 *
 * Implementation: PhoneCamera (phone-app) – the phone's own cameras via
 * CameraX, or the Rokid glasses' USB camera via GlassesUsbCamera.
 *
 * The rest of the app only talks to this interface, so the camera can be
 * swapped without touching the recognition logic.
 */
interface CameraSource {
    /**
     * Starts delivering frames to [onFrame]. It is called on a background
     * thread, one frame at a time: if processing is slow, frames are dropped
     * rather than queued, so results never lag behind reality.
     */
    fun start(onFrame: (CameraFrame) -> Unit)
    fun stop()
}
