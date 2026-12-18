package com.jim.studentlens.features

import android.app.AlertDialog
import android.content.Context
import android.view.View
import android.widget.TextView
import com.jim.studentlens.Diagnostics
import com.jim.studentlens.display.GlassesHud
import com.jim.studentlens.gestures.Gesture
import com.jim.studentlens.gestures.HandGestures

/**
 * The mode switcher: turns the [features] on and off, remembers which were on,
 * shows what is running in [line] (under the mode chip) and routes hand
 * gestures to the modes that want them. Face recognition is not a mode here:
 * it always runs.
 *
 * Call everything on the main thread; create in onCreate (features register
 * their "open file" screens there).
 */
class FeatureSwitcher(
    private val context: Context,
    private val features: List<Feature>,
    private val gestures: HandGestures,
    private val hud: GlassesHud,
    private val line: TextView,
    private val diagnostics: Diagnostics,
) {
    private val prefs = context.getSharedPreferences("features", Context.MODE_PRIVATE)

    init {
        gestures.onGesture = ::onGesture
        line.setOnClickListener { showActions() }
    }

    /** Turns the modes that were on last time back on. */
    fun start() {
        val on = prefs.getStringSet(KEY_ON, emptySet())!!
        features.filter { it.key in on }.forEach { it.turnOn() }
        refresh()
    }

    /** Updates the line under the chip and whether the hand tracker runs. Modes call this when their status changes. */
    fun refresh() {
        val parts = features.filter { it.isOn }.map { it.status() ?: it.title.uppercase() }
        line.text = parts.joinToString("  ·  ")
        line.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
        gestures.enabled = features.any { it.isOn && it.wantsGestures }
        val on = features.filter { it.isOn }.mapTo(HashSet()) { it.key }
        if (on != prefs.getStringSet(KEY_ON, emptySet())) prefs.edit().putStringSet(KEY_ON, on).apply()
    }

    /** The "Modes" dialog: a switch per mode. */
    fun chooseModes() {
        val labels = features.map { "${it.title} – ${it.description}" }.toTypedArray()
        val checked = BooleanArray(features.size) { features[it].isOn }
        AlertDialog.Builder(context)
            .setTitle("Modes (face recognition always runs)")
            .setMultiChoiceItems(labels, checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Apply") { _, _ ->
                features.forEachIndexed { i, f ->
                    if (checked[i] && !f.isOn) {
                        diagnostics.log("mode on: ${f.key}")
                        f.turnOn()
                        f.onTurnedOnByUser()
                    } else if (!checked[i] && f.isOn) {
                        diagnostics.log("mode off: ${f.key}")
                        f.turnOff()
                    }
                }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Tapping the line: every running mode's actions in one list. */
    private fun showActions() {
        val actions = features.filter { it.isOn }.flatMap { f -> f.actions().map { (label, run) -> "${f.title}: $label" to run } } +
            ("Modes…" to ::chooseModes)
        AlertDialog.Builder(context)
            .setItems(actions.map { it.first }.toTypedArray()) { _, i -> actions[i].second() }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun onGesture(gesture: Gesture) {
        val takers = features.filter { it.isOn && it.wantsGestures }
        if (takers.isEmpty()) return
        diagnostics.log("gesture: $gesture")
        when (gesture) {
            Gesture.SWIPE_LEFT -> hud.flash("◀ SWIPE", 800)
            Gesture.SWIPE_RIGHT -> hud.flash("SWIPE ▶", 800)
            Gesture.SWIPE_UP -> hud.flash("▲ SCROLL", 800)
            Gesture.SWIPE_DOWN -> hud.flash("▼ SCROLL", 800)
            is Gesture.Ring -> Unit // the ring-focus mode shows its own messages
        }
        takers.forEach { it.onGesture(gesture) }
    }

    fun release() {
        features.forEach { it.release() }
        gestures.release()
    }

    private companion object {
        const val KEY_ON = "on"
    }
}
