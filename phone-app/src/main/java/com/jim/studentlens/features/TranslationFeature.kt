package com.jim.studentlens.features

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.jim.studentlens.Diagnostics
import com.jim.studentlens.display.GlassesHud
import com.jim.studentlens.translation.Language
import com.jim.studentlens.translation.LiveTranslator
import com.jim.studentlens.translation.LiveTranslator.Event
import com.jim.studentlens.translation.LiveTranslator.Microphone
import com.jim.studentlens.translation.TalkBackTarget
import com.jim.studentlens.whisper.WhisperModel
import kotlin.concurrent.thread

/**
 * Live translation as a mode of the app: the options, the one-time model
 * download, and showing what the translation module ([LiveTranslator]) hears –
 * subtitles at the bottom of the glasses and on the phone. All the listening,
 * recognising and translating happens in the translation module.
 *
 * Talk-back: the teacher's answer is collected until they have finished, then
 * spoken in the chosen language (or that of whoever spoke to them last).
 *
 * Keeps the phone screen on while listening: Android gives an app silence
 * instead of sound once the screen turns off (measured on the phone).
 */
class TranslationFeature(
    private val activity: ComponentActivity,
    private val hud: GlassesHud,
    private val panel: PhonePanel,
    private val diagnostics: Diagnostics,
    /** True while the debug overlay is on: only then is the heard text written to the log. */
    private val debugging: () -> Boolean,
    private val onChanged: () -> Unit,
) : Feature {

    override val key = "translation"
    override val title = "Live translation"
    override val description = "English / Russian / Chinese subtitles in the glasses (offline)"

    override var isOn = false
        private set

    private val translator = LiveTranslator(activity, diagnostics::log).apply { onEvent = ::onEvent }
    private val prefs = activity.getSharedPreferences("translation", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var state = "OFF"
    private var paused = false
    private var clipLabel: String? = null
    private var clipsSaved = 0
    private val subtitles = ArrayDeque<Pair<String, Long>>()

    // ---------- Saved options ----------

    private var mine: Language
        get() = enumOr(prefs.getString("mine", null), Language.ENGLISH)
        set(v) = prefs.edit().putString("mine", v.name).apply()
    /** The languages listened for: all three, or a pair. */
    private var candidates: List<Language>
        get() = prefs.getString("candidates", null)?.split(',')?.mapNotNull { n -> Language.entries.find { it.name == n } }
            ?.takeIf { it.size >= 2 } ?: Language.entries
        set(v) = prefs.edit().putString("candidates", v.joinToString(",") { it.name }).apply()
    /** Saved as "off", "last" or a language name. */
    private var talkBack: TalkBackTarget
        get() = when (val v = prefs.getString("talk_back", "off")) {
            "last" -> TalkBackTarget.LastSpeaker
            else -> Language.entries.find { it.name == v }?.let { TalkBackTarget.To(it) } ?: TalkBackTarget.Off
        }
        set(v) = prefs.edit().putString("talk_back", when (v) {
            TalkBackTarget.Off -> "off"
            TalkBackTarget.LastSpeaker -> "last"
            is TalkBackTarget.To -> v.language.name
        }).apply()

    private fun TalkBackTarget.label() = when (this) {
        TalkBackTarget.Off -> "off"
        TalkBackTarget.LastSpeaker -> "the last speaker's language"
        is TalkBackTarget.To -> language.label
    }
    private var readAloud: Boolean
        get() = prefs.getBoolean("read_aloud", false)
        set(v) = prefs.edit().putBoolean("read_aloud", v).apply()
    private var model: WhisperModel
        get() = enumOr(prefs.getString("model", null), WhisperModel.BASE)
        set(v) = prefs.edit().putString("model", v.name).apply()
    private var microphone: Microphone
        get() = enumOr(prefs.getString("mic", null), Microphone.GLASSES)
        set(v) = prefs.edit().putString("mic", v.name).apply()

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    private val askMicrophone = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) begin() else {
            toast("Live translation needs the microphone")
            off()
        }
    }

    private val expireSubtitles = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            if (subtitles.removeAll { now - it.second > SUBTITLE_MS }) showSubtitles()
            main.postDelayed(this, 1000)
        }
    }

    // ---------- Feature ----------

    override fun turnOn() {
        isOn = true
        paused = false
        main.post(expireSubtitles)
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        } else begin()
    }

    override fun turnOff() {
        isOn = false
        clipLabel = null
        translator.stop()
        keepScreenOn(false)
        main.removeCallbacks(expireSubtitles)
        subtitles.clear()
        showSubtitles()
        state = "OFF"
    }

    override fun status(): String {
        val langs = if (candidates.size == Language.entries.size) "ALL" else candidates.joinToString("/") { it.tag }
        return "TRANSLATE → ${mine.tag} ($langs) · $state" + (clipLabel?.let { " · REC ${it.uppercase()} $clipsSaved" } ?: "")
    }

    override fun actions(): List<Pair<String, () -> Unit>> = listOfNotNull(
        "My language: ${mine.label} (change)" to ::chooseMine,
        "Listen for: ${if (candidates.size == 3) "all three" else candidates.joinToString(" + ") { it.label }} (change)" to ::chooseCandidates,
        "Talk back in: ${talkBack.label()} (change)" to ::chooseTalkBack,
        "Read translations aloud to me: ${if (readAloud) "on" else "off"} (change)" to { readAloud = !readAloud; restart() },
        "Speech model: ${model.label} (change)" to ::chooseModel,
        "Microphone: ${if (microphone == Microphone.GLASSES) "glasses" else "phone"} (change)" to {
            microphone = if (microphone == Microphone.GLASSES) Microphone.PHONE else Microphone.GLASSES
            restart()
        },
        (if (paused) "Resume listening" else "Pause listening") to {
            paused = !paused
            if (paused) {
                translator.stop()
                keepScreenOn(false)
                state = "PAUSED"
                onChanged()
            } else begin()
        },
        if (talkBack != TalkBackTarget.Off) "Speak my answer now" to { translator.answerNow() } else null,
        (if (clipLabel == null) "Record test clips…" else "Stop recording test clips ($clipsSaved saved)") to ::toggleClips,
    )

    override fun release() {
        translator.release()
    }

    // ---------- Starting ----------

    private fun begin() {
        if (!isOn || paused) return
        if (!model.isReady(activity.filesDir)) return askDownload()
        keepScreenOn(true)
        translator.start(
            LiveTranslator.Settings(
                mine = mine,
                candidates = candidates,
                talkBack = talkBack,
                readAloud = readAloud,
                model = model,
                microphone = microphone,
                logText = debugging(),
                clipLabel = clipLabel,
            )
        )
    }

    private fun restart() {
        if (isOn && !paused) begin()
        onChanged()
    }

    private fun askDownload() {
        AlertDialog.Builder(activity)
            .setTitle("Download the speech model?")
            .setMessage("Live translation runs offline, but needs the ${model.label} speech model (Whisper) and the " +
                "translation models (about 30 MB per language, Google ML Kit). They are downloaded once. Use Wi-Fi if you can.")
            .setPositiveButton("Download") { _, _ -> download() }
            .setNegativeButton("Cancel") { _, _ -> off() }
            .setCancelable(false)
            .show()
    }

    private fun download() {
        val chosen = model
        state = "DOWNLOADING 0%"
        onChanged()
        thread(name = "whisper-download") {
            try {
                chosen.download(activity.filesDir) { p ->
                    main.post {
                        state = "DOWNLOADING ${(p * 100).toInt()}%"
                        onChanged()
                    }
                }
                main.post { begin() }
            } catch (e: Exception) {
                diagnostics.log("translation: model download failed: $e")
                main.post {
                    toast("Download failed: ${e.message}")
                    off()
                }
            }
        }
    }

    // ---------- Events from the translation module ----------

    private fun onEvent(e: Event) {
        when (e) {
            is Event.Status -> {
                if (e.text != "OFF" || !isOn) state = e.text
                onChanged()
            }
            is Event.Subtitle -> {
                subtitles.addLast(e.text to SystemClock.elapsedRealtime())
                while (subtitles.size > MAX_SUBTITLES) subtitles.removeFirst()
                showSubtitles()
            }
            is Event.Problem -> {
                toast(e.message)
                if (e.fatal) off()
            }
            is Event.ClipSaved -> {
                clipsSaved++
                onChanged()
            }
        }
    }

    private fun showSubtitles() {
        val lines = subtitles.map { it.first }
        hud.setSubtitles(lines)
        panel.set(key, lines.joinToString("\n").ifEmpty { null })
    }

    // ---------- Options ----------

    private fun chooseMine() {
        val all = Language.entries
        AlertDialog.Builder(activity)
            .setTitle("My language – everything else is translated into it")
            .setSingleChoiceItems(all.map { it.label }.toTypedArray(), all.indexOf(mine)) { d, i ->
                d.dismiss()
                mine = all[i]
                if (mine !in candidates) candidates = Language.entries
                if ((talkBack as? TalkBackTarget.To)?.language == mine) talkBack = TalkBackTarget.Off
                restart()
            }
            .show()
    }

    private fun chooseCandidates() {
        val others = Language.entries.filter { it != mine }
        val choices = listOf(Language.entries) + others.map { listOf(mine, it) }
        val labels = listOf("All three (automatic)") + others.map { "${mine.label} + ${it.label} only (more reliable)" }
        AlertDialog.Builder(activity)
            .setTitle("Listen for")
            .setSingleChoiceItems(labels.toTypedArray(), choices.indexOfFirst { it.toSet() == candidates.toSet() }) { d, i ->
                d.dismiss()
                candidates = choices[i]
                restart()
            }
            .show()
    }

    /** Talk-back: my answer, once I have finished, spoken back in this language. */
    private fun chooseTalkBack() {
        val choices = listOf(TalkBackTarget.Off, TalkBackTarget.LastSpeaker) +
            Language.entries.filter { it != mine }.map { TalkBackTarget.To(it) }
        val labels = listOf("Off", "Whoever spoke to me last") + Language.entries.filter { it != mine }.map { it.label }
        AlertDialog.Builder(activity)
            .setTitle("Talk back: when I've finished answering, say it in…")
            .setSingleChoiceItems(labels.toTypedArray(), choices.indexOf(talkBack)) { d, i ->
                d.dismiss()
                talkBack = choices[i]
                if (talkBack != TalkBackTarget.Off) toast("Answer normally; about 2 seconds after you stop, it is spoken in ${talkBack.label()}")
                restart()
            }
            .show()
    }

    private fun chooseModel() {
        val all = WhisperModel.entries
        AlertDialog.Builder(activity)
            .setTitle("Speech model")
            .setSingleChoiceItems(all.map { it.label + if (it.isReady(activity.filesDir)) " ✓" else "" }.toTypedArray(), all.indexOf(model)) { d, i ->
                d.dismiss()
                model = all[i]
                restart()
            }
            .show()
    }

    /**
     * Test clips for the bench (whisper/bench): every piece of speech is saved as a
     * WAV file labelled with the language about to be spoken, in the app's own
     * folder (Android/data/com.jim.studentlens/files/testclips), until switched off.
     */
    private fun toggleClips() {
        if (clipLabel != null) {
            clipLabel = null
            toast("$clipsSaved test clips saved")
            restart()
            return
        }
        val labels = listOf("en" to "English", "ru" to "Russian", "zh" to "Chinese", "noise" to "No speech (room noise)")
        AlertDialog.Builder(activity)
            .setTitle("What will be said? Each sentence is saved as a test clip.")
            .setItems(labels.map { it.second }.toTypedArray()) { _, i ->
                clipLabel = labels[i].first
                clipsSaved = 0
                toast("Recording ${labels[i].second} test clips – speak normally, one sentence at a time")
                restart()
            }
            .show()
    }

    private fun off() {
        turnOff()
        onChanged()
    }

    private fun keepScreenOn(on: Boolean) {
        if (on) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private companion object {
        const val MAX_SUBTITLES = 3
        const val SUBTITLE_MS = 12_000L
    }
}
