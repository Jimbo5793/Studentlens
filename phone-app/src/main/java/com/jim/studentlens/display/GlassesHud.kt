package com.jim.studentlens.display

import android.app.Presentation
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.WindowManager
import com.jim.studentlens.recognition.TrackedFace
import com.jim.studentlens.students.Student

/**
 * Display for the Rokid glasses. Plugged into the phone, the glasses are an
 * external screen (USB-C video), so the card is drawn with Android's
 * Presentation API: a window on the second screen while the phone keeps its
 * own UI. Black is see-through in the glasses, so only what
 * [GlassesOverlayView] draws is visible: face boxes with names, the crosshair,
 * the card and, while attendance is taken, a counter.
 *
 * Follows plug/unplug by itself. No debug text, which would clutter the
 * teacher's view.
 */
class GlassesHud(private val context: Context) : Display {

    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var presentation: Presentation? = null
    private var overlay: GlassesOverlayView? = null
    /** The last card, re-applied when the glasses are plugged in mid-card. */
    private var cardName: String? = null
    private var cardDetails: String? = null
    private var alignment = floatArrayOf(1f, 0f, 0f)
    private var statusLine: String? = null
    private var panel: Triple<String?, List<String>, Int> = Triple(null, emptyList(), 0)
    private var subtitles: List<String> = emptyList()

    /** Told when the glasses' screen appears or goes. Called on the main thread. */
    var onConnectionChanged: ((connected: Boolean) -> Unit)? = null

    val isConnected: Boolean get() = presentation != null

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = refresh()
        override fun onDisplayRemoved(displayId: Int) = refresh()
        override fun onDisplayChanged(displayId: Int) = Unit
    }

    /** Call on the main thread, e.g. from onCreate. */
    fun start() {
        displayManager.registerDisplayListener(listener, mainHandler)
        refresh()
    }

    fun stop() {
        displayManager.unregisterDisplayListener(listener)
        dismiss()
    }

    override fun showFaces(faces: List<TrackedFace>, primary: TrackedFace?, frameWidth: Int, frameHeight: Int) {
        mainHandler.post { overlay?.setFaces(faces, primary, frameWidth, frameHeight) }
    }

    override fun showCard(student: Student?) {
        val name = student?.details?.name?.uppercase()
        val details = student?.details?.groupAndRole
        mainHandler.post {
            if (name == cardName && details == cardDetails) return@post
            cardName = name
            cardDetails = details
            overlay?.setCard(name, details)
        }
    }

    override fun showDebug(info: DebugInfo) = Unit

    /** A line at the top of the glasses, e.g. "ATTENDANCE 7/10"; null hides it. Call on the main thread. */
    fun setStatusLine(text: String?) {
        statusLine = text
        overlay?.setStatusLine(text)
    }

    /** The teleprompter panel (see GlassesOverlayView.setPanel). Call on the main thread. */
    fun setPanel(header: String?, lines: List<String>, scroll: Int) {
        panel = Triple(header, lines, scroll)
        overlay?.setPanel(header, lines, scroll)
    }

    /** How far the panel's text can scroll, or null if the glasses aren't connected. Call on the main thread. */
    val panelMaxScroll: Int? get() = overlay?.panelMaxScroll

    /** Subtitles at the bottom; empty hides them. Call on the main thread. */
    fun setSubtitles(lines: List<String>) {
        subtitles = lines
        overlay?.setSubtitles(lines)
    }

    /** Problem markers after a snapshot (not kept for a re-plug: they are brief). Call on the main thread. */
    fun showMarkers(markers: List<GlassesOverlayView.Marker>, frameWidth: Int, frameHeight: Int, durationMs: Long) {
        overlay?.setMarkers(markers, frameWidth, frameHeight, durationMs)
    }

    /** Also told about every [flash] (the phone shows them too). Called on the main thread. */
    var onFlash: ((text: String, durationMs: Long) -> Unit)? = null

    /** A short message under the status line (and on the phone). Call on the main thread. */
    fun flash(text: String, durationMs: Long = 3000) {
        overlay?.flash(text, durationMs)
        onFlash?.invoke(text, durationMs)
    }

    /** See GlassesOverlayView.setAlignment. Call on the main thread. */
    fun setAlignment(zoom: Float, offsetX: Float, offsetY: Float) {
        alignment = floatArrayOf(zoom, offsetX, offsetY)
        overlay?.setAlignment(zoom, offsetX, offsetY)
    }

    private fun refresh() {
        val external = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
        val current = presentation
        if (current != null && current.display.displayId == external?.displayId) return

        val wasConnected = current != null
        dismiss()
        if (external != null) {
            Log.i(TAG, "Glasses display connected: ${external.name} ${external.mode.physicalWidth}x${external.mode.physicalHeight}")
            show(external)
        }
        // Only real changes, so starting without glasses doesn't report "disconnected"
        if (isConnected != wasConnected) onConnectionChanged?.invoke(isConnected)
    }

    private fun show(target: android.view.Display) {
        val view = GlassesOverlayView(context).apply {
            setCard(cardName, cardDetails)
            setAlignment(alignment[0], alignment[1], alignment[2])
            setStatusLine(statusLine)
            setPanel(panel.first, panel.second, panel.third)
            setSubtitles(subtitles)
        }
        val p = Presentation(context, target).apply {
            setContentView(view)
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        try {
            p.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.w(TAG, "Glasses display went away before it could be used", e)
            return
        }
        presentation = p
        overlay = view
    }

    private fun dismiss() {
        presentation?.dismiss()
        presentation = null
        overlay = null
    }

    private companion object {
        const val TAG = "StudentLens"
    }
}
