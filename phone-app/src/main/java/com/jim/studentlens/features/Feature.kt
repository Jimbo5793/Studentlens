package com.jim.studentlens.features

import android.view.View
import android.widget.TextView
import com.jim.studentlens.gestures.Gesture

/**
 * A mode that can be switched on and off while face recognition keeps running
 * (teleprompter, live translation, heat map). Modes are independent of each
 * other: several can be on at once, each using its own area of the glasses.
 *
 * Shared building blocks are handed in when a mode is created (camera frames
 * through the pipeline, the glasses display, the phone panel, gestures,
 * diagnostics); a mode never reaches into another one.
 * All methods are called on the main thread.
 */
interface Feature {
    /** Stable id for saving which modes were on. */
    val key: String
    val title: String
    /** One line for the mode chooser. */
    val description: String

    val isOn: Boolean
    fun turnOn()
    fun turnOff()

    /** True while on and wanting hand gestures (the hand tracker only runs when some mode does). */
    val wantsGestures: Boolean get() = false
    fun onGesture(gesture: Gesture) {}

    /** A few words for the line under the mode chip, e.g. "PROMPTER 3/12"; null for nothing. */
    fun status(): String? = null

    /** What the teacher can do with this mode, offered when the line under the chip is tapped. */
    fun actions(): List<Pair<String, () -> Unit>> = emptyList()

    /** Called right after the teacher switched this mode on in the Modes list (not when restored at start-up). */
    fun onTurnedOnByUser() {}

    /** Called when the app closes. */
    fun release() {}
}

/**
 * The text area on the phone above the bottom bar, shared by the modes: each
 * writes its own section (e.g. teleprompter text, subtitles), shown one under
 * the other. Call on the main thread.
 */
class PhonePanel(private val view: TextView) {

    private val sections = linkedMapOf<String, String>()

    /** The finger scrolled the text: [topLine] is now at the top, out of [maxLines] it can scroll. */
    var onUserScroll: ((topLine: Int, maxLines: Int) -> Unit)? = null
    /** A quick sideways swipe on the panel; [left] = towards the left. */
    var onSwipe: ((left: Boolean) -> Unit)? = null
    /** A tap on the panel. */
    var onTap: (() -> Unit)? = null

    /** Set while the app scrolls the text itself, so that isn't taken for the finger. */
    private var scrollingByApp = false

    init {
        // Longer than its 8 lines: scroll it with a finger
        view.movementMethod = android.text.method.ScrollingMovementMethod()
        view.isVerticalScrollBarEnabled = true
        view.setOnScrollChangeListener { _, _, y, _, _ ->
            if (scrollingByApp) return@setOnScrollChangeListener
            val layout = view.layout ?: return@setOnScrollChangeListener
            onUserScroll?.invoke(layout.getLineForVertical(y), maxScrollLines())
        }
        val gestures = android.view.GestureDetector(view.context, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: android.view.MotionEvent) = true

            override fun onSingleTapUp(e: android.view.MotionEvent): Boolean {
                val tap = onTap ?: return false
                tap()
                return true
            }

            override fun onFling(e1: android.view.MotionEvent?, e2: android.view.MotionEvent, vx: Float, vy: Float): Boolean {
                // Clearly sideways and quick: a page turn; up/down stays scrolling
                if (kotlin.math.abs(vx) < SWIPE_MIN_SPEED || kotlin.math.abs(vx) < 2 * kotlin.math.abs(vy)) return false
                val swipe = onSwipe ?: return false
                swipe(vx < 0)
                return true
            }
        })
        // Watch the touches, but let the text view scroll as before
        @Suppress("ClickableViewAccessibility")
        view.setOnTouchListener { _, e ->
            gestures.onTouchEvent(e)
            false
        }
    }

    fun set(key: String, text: String?) {
        if (text.isNullOrBlank()) sections.remove(key) else sections[key] = text
        view.text = sections.values.joinToString("\n\n")
        view.visibility = if (sections.isEmpty()) View.GONE else View.VISIBLE
    }

    /** How many lines the text can scroll (0 = it all fits, or not laid out yet). */
    fun maxScrollLines(): Int {
        val layout = view.layout ?: return 0
        val visible = (view.height - view.totalPaddingTop - view.totalPaddingBottom) / view.lineHeight.coerceAtLeast(1)
        return (layout.lineCount - visible).coerceAtLeast(0)
    }

    /** Scrolls so that line [line] is at the top (after the text has been laid out). */
    fun scrollToLine(line: Int) {
        view.post {
            val layout = view.layout ?: return@post
            scrollingByApp = true
            view.scrollTo(0, layout.getLineTop(line.coerceIn(0, maxScrollLines())))
            scrollingByApp = false
        }
    }

    private companion object {
        /** Pixels per second for a sideways swipe to count as a page turn. */
        const val SWIPE_MIN_SPEED = 800f
    }
}
