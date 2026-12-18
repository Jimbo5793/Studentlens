package com.jim.studentlens.features

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.jim.studentlens.Diagnostics
import com.jim.studentlens.display.GlassesHud
import com.jim.studentlens.gestures.Gesture
import com.jim.studentlens.teleprompter.PptxReader
import com.jim.studentlens.teleprompter.Slide
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/**
 * Teleprompter: the text of a PowerPoint presentation, slide by slide, in the
 * top of the glasses – the speaker notes if the slide has any, otherwise the
 * slide's own text. Text only scrolls when the teacher scrolls it (no automatic scrolling).
 *
 * Gestures: swipe left = next slide, swipe right = previous (or the other way
 * round, see actions); hand up = scroll on (the text moves up), hand down =
 * scroll back.
 *
 * Only the text is kept (teleprompter.json in the app's private storage), not
 * the file, so it is there again after a restart.
 */
class TeleprompterFeature(
    private val activity: ComponentActivity,
    private val hud: GlassesHud,
    private val panel: PhonePanel,
    private val diagnostics: Diagnostics,
    private val onChanged: () -> Unit,
) : Feature {

    override val key = "teleprompter"
    override val title = "Teleprompter"
    override val description = "a PowerPoint's notes in the glasses; swipe sideways for slides, up/down to scroll"

    override var isOn = false
        private set
    override val wantsGestures: Boolean get() = isOn && slides.isNotEmpty()

    private var deckName: String? = null
    private var slides: List<Slide> = emptyList()
    private var index = 0
    private var scroll = 0
    private val prefs = activity.getSharedPreferences("teleprompter", 0)
    private var swipeLeftIsNext: Boolean
        get() = prefs.getBoolean("left_is_next", true)
        set(value) = prefs.edit().putBoolean("left_is_next", value).apply()

    private val file = File(activity.filesDir, "teleprompter.json")

    private val open = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load(uri)
    }

    /**
     * Starts empty: nothing is shown until the teacher opens a presentation (the last
     * one is offered in the actions). The phone's text box is the teleprompter's
     * remote: scroll it to scroll the glasses, swipe it to turn the page, tap it
     * to open a presentation while none is open.
     */
    override fun turnOn() {
        isOn = true
        slides = emptyList()
        deckName = null
        index = 0
        scroll = 0
        panel.onUserScroll = ::onPhoneScrolled
        panel.onSwipe = { left -> go(if (left) 1 else -1) }
        panel.onTap = { if (slides.isEmpty()) openFile() }
        show()
    }

    /** Switched on in the Modes list: ask for the presentation straight away. */
    override fun onTurnedOnByUser() = openFile()

    override fun turnOff() {
        isOn = false
        panel.onUserScroll = null
        panel.onSwipe = null
        panel.onTap = null
        hud.setPanel(null, emptyList(), 0)
        panel.set(key, null)
    }

    /** The finger scrolled the phone's box: the glasses follow (in proportion – they wrap differently). */
    private fun onPhoneScrolled(topLine: Int, phoneMax: Int) {
        val slide = slides.getOrNull(index) ?: return
        val glassesMax = hud.panelMaxScroll
        scroll = if (glassesMax == null) topLine else topLine * glassesMax / phoneMax.coerceAtLeast(1)
        val header = "${slide.number}/${slides.size}" + (slide.title?.let { " · ${it.uppercase()}" } ?: "")
        hud.setPanel(header, slide.prompt.ifEmpty { listOf("(no text on this slide)") }, scroll)
    }

    override fun status(): String =
        if (slides.isEmpty()) "PROMPTER (no file)" else "PROMPTER ${index + 1}/${slides.size}"

    override fun actions() = listOfNotNull(
        "Open presentation…" to ::openFile,
        savedName()?.let { name -> "Open last presentation ($name)" to ::openLast },
        "Next slide" to { go(1) },
        "Previous slide" to { go(-1) },
        "Scroll on" to { scrollBy(SCROLL_STEP) },
        "Scroll back" to { scrollBy(-SCROLL_STEP) },
        "Go to slide…" to ::chooseSlide,
        "Swipe direction: ${if (swipeLeftIsNext) "left = next" else "right = next"} (change)" to {
            swipeLeftIsNext = !swipeLeftIsNext
            toast(if (swipeLeftIsNext) "Swipe left for the next slide" else "Swipe right for the next slide")
        },
    )

    override fun onGesture(gesture: Gesture) {
        when (gesture) {
            Gesture.SWIPE_LEFT -> go(if (swipeLeftIsNext) 1 else -1)
            Gesture.SWIPE_RIGHT -> go(if (swipeLeftIsNext) -1 else 1)
            Gesture.SWIPE_UP -> scrollBy(SCROLL_STEP)
            Gesture.SWIPE_DOWN -> scrollBy(-SCROLL_STEP)
            is Gesture.Ring -> Unit // ring focus, not the teleprompter
        }
    }

    /** Scrolling: [lines] on (positive) or back. */
    private fun scrollBy(lines: Int) {
        if (slides.isEmpty()) return
        val max = maxScroll()
        val next = (scroll.coerceAtMost(max) + lines).coerceIn(0, max)
        if (next == scroll) {
            hud.flash(if (lines > 0) "END OF NOTES" else "TOP OF NOTES", 1000)
            return
        }
        scroll = next
        show()
    }

    /** How far the text can scroll in the glasses (as wrapped there); a generous limit without glasses. */
    /** How far the text can scroll: as wrapped in the glasses, or on the phone when they're not connected. */
    private fun maxScroll(): Int = hud.panelMaxScroll ?: panel.maxScrollLines()

    private fun openFile() {
        open.launch(arrayOf(PPTX_MIME, "application/octet-stream"))
    }

    private fun go(step: Int) {
        if (slides.isEmpty()) return
        val next = (index + step).coerceIn(0, slides.lastIndex)
        if (next == index) {
            hud.flash(if (step > 0) "LAST SLIDE" else "FIRST SLIDE", 1200)
            return
        }
        index = next
        scroll = 0
        save()
        show()
    }

    private fun chooseSlide() {
        if (slides.isEmpty()) return
        val labels = slides.map { "${it.number}. ${it.title ?: it.prompt.firstOrNull() ?: "(no text)"}" }.toTypedArray()
        android.app.AlertDialog.Builder(activity)
            .setTitle(deckName)
            .setItems(labels) { _, i -> go(i - index) }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun show() {
        if (!isOn) return
        val slide = slides.getOrNull(index)
        if (slide == null) {
            hud.setPanel("TELEPROMPTER · open a presentation on the phone", emptyList(), 0)
            panel.set(key, "TELEPROMPTER · tap here to open a presentation")
        } else {
            val header = "${slide.number}/${slides.size}" + (slide.title?.let { " · ${it.uppercase()}" } ?: "")
            val lines = slide.prompt.ifEmpty { listOf("(no text on this slide)") }
            hud.setPanel(header, lines, scroll)
            panel.set(key, header + "\n" + lines.joinToString("\n"))
            // The phone's box follows the scrolling too (its lines wrap differently, so in proportion)
            val glassesMax = hud.panelMaxScroll
            panel.scrollToLine(if (glassesMax == null) scroll else scroll * panel.maxScrollLines() / glassesMax.coerceAtLeast(1))
        }
        onChanged()
    }

    private fun load(uri: Uri) {
        val name = displayName(uri)
        thread(name = "pptx") {
            val result = try {
                activity.contentResolver.openInputStream(uri)!!.use { PptxReader.read(it) }
            } catch (e: Exception) {
                diagnostics.log("teleprompter: could not read $name: $e")
                null
            }
            activity.runOnUiThread {
                when {
                    result == null -> toast("Could not read this file – is it a PowerPoint (.pptx)?")
                    result.isEmpty() -> toast("No slides found")
                    else -> {
                        deckName = name
                        slides = result
                        index = 0
                        scroll = 0
                        save()
                        toast("${result.size} slides · ${result.count { it.notes.isNotEmpty() }} with speaker notes")
                        show()
                    }
                }
            }
        }
    }

    private fun save() {
        val json = JSONObject().put("name", deckName).put("index", index).put("slides", JSONArray().apply {
            slides.forEach { s ->
                put(JSONObject().put("n", s.number).put("title", s.title ?: JSONObject.NULL)
                    .put("body", JSONArray(s.body)).put("notes", JSONArray(s.notes)))
            }
        })
        try {
            file.writeText(json.toString())
        } catch (e: Exception) {
            diagnostics.log("teleprompter: could not save: $e")
        }
    }

    /** The name of the presentation saved last time, or null. */
    private fun savedName(): String? = try {
        if (file.exists()) JSONObject(file.readText()).optString("name").ifEmpty { null } else null
    } catch (e: Exception) {
        null
    }

    private fun openLast() {
        restore()
        scroll = 0
        if (slides.isEmpty()) toast("The last presentation could not be opened") else show()
    }

    private fun restore() {
        if (!file.exists()) return
        try {
            val o = JSONObject(file.readText())
            val arr = o.getJSONArray("slides")
            fun list(a: JSONArray) = List(a.length()) { a.getString(it) }
            slides = List(arr.length()) { i ->
                val s = arr.getJSONObject(i)
                Slide(s.getInt("n"), if (s.isNull("title")) null else s.getString("title"), list(s.getJSONArray("body")), list(s.getJSONArray("notes")))
            }
            deckName = o.optString("name")
            index = o.optInt("index").coerceIn(0, (slides.size - 1).coerceAtLeast(0))
        } catch (e: Exception) {
            diagnostics.log("teleprompter: saved text unreadable: $e")
        }
    }

    private fun displayName(uri: Uri): String = try {
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "presentation"
    } catch (e: Exception) {
        "presentation"
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val PPTX_MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        const val MAX_SCROLL = 200
        /** Lines per up/down swipe (the glasses show 5 at a time). */
        const val SCROLL_STEP = 3
    }
}
