package com.jim.studentlens.features

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.jim.studentlens.Diagnostics
import com.jim.studentlens.display.GlassesHud
import com.jim.studentlens.speech.SpeechSegmenter
import com.jim.studentlens.speech.TranscriptFilter
import com.jim.studentlens.whisper.WhisperEngine
import com.jim.studentlens.whisper.WhisperModel
import java.util.Locale
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Live translation between English, Russian and Chinese, as subtitles at the
 * bottom of the glasses (face recognition keeps running above them).
 *
 * The teacher picks their own language. Everything said in another of the
 * three languages is translated into it and shown (and, if wanted, read
 * aloud). Optionally the teacher's own words are translated for listeners
 * into a chosen language and read aloud through the speaker.
 *
 *   microphone (glasses or phone) -> SpeechSegmenter (pieces of speech)
 *     -> Whisper (offline: language + text)          [existing model, whisper.cpp]
 *     -> ML Kit Translation (offline after download) [existing models, Google]
 *     -> subtitles / Android text-to-speech
 *
 * Nothing is recorded or kept: audio lives only until it is transcribed.
 * The internet is only used once, to download the models.
 */
class TranslationFeature(
    private val activity: ComponentActivity,
    private val hud: GlassesHud,
    private val panel: PhonePanel,
    private val diagnostics: Diagnostics,
    private val onChanged: () -> Unit,
) : Feature {

    enum class Language(val whisper: String, val mlKit: String, val locale: Locale, val label: String, val tag: String) {
        ENGLISH("en", TranslateLanguage.ENGLISH, Locale.ENGLISH, "English", "EN"),
        RUSSIAN("ru", TranslateLanguage.RUSSIAN, Locale.forLanguageTag("ru-RU"), "Русский", "RU"),
        CHINESE("zh", TranslateLanguage.CHINESE, Locale.SIMPLIFIED_CHINESE, "中文", "ZH");

        companion object {
            fun ofWhisper(code: String) = entries.firstOrNull { it.whisper == code }
        }
    }

    enum class Microphone(val label: String) { GLASSES("Glasses"), PHONE("Phone") }

    override val key = "translation"
    override val title = "Live translation"
    override val description = "English / Russian / Chinese subtitles in the glasses (offline)"

    override var isOn = false
        private set

    private val prefs = activity.getSharedPreferences("translation", Context.MODE_PRIVATE)
    private var myLanguage: Language
        get() = Language.valueOf(prefs.getString("mine", Language.ENGLISH.name)!!)
        set(v) = prefs.edit().putString("mine", v.name).apply()
    private var listenerLanguage: Language?
        get() = prefs.getString("listeners", null)?.let(Language::valueOf)
        set(v) = prefs.edit().putString("listeners", v?.name).apply()
    private var readAloud: Boolean
        get() = prefs.getBoolean("read_aloud", false)
        set(v) = prefs.edit().putBoolean("read_aloud", v).apply()
    private var model: WhisperModel
        get() = WhisperModel.valueOf(prefs.getString("model", WhisperModel.SMALL.name)!!)
        set(v) = prefs.edit().putString("model", v.name).apply()
    private var microphone: Microphone
        get() = Microphone.valueOf(prefs.getString("mic", Microphone.GLASSES.name)!!)
        set(v) = prefs.edit().putString("mic", v.name).apply()

    private val main = Handler(Looper.getMainLooper())
    private var state = "OFF"
    private var paused = false

    // Audio and recognition threads
    @Volatile private var listening = false
    /** Set while our own text-to-speech talks, so it isn't heard and translated again. */
    @Volatile private var speaking = false
    private var recorder: Thread? = null
    private var worker: Thread? = null
    private val pieces = LinkedBlockingDeque<FloatArray>()

    private val translators = HashMap<Pair<Language, Language>, Translator>()
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    /** Shown subtitles: text and when it appeared. */
    private val subtitles = ArrayDeque<Pair<String, Long>>()

    private val askMicrophone = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) prepare() else {
            toast("Live translation needs the microphone")
            turnOff()
            onChanged()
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
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        } else prepare()
        main.post(expireSubtitles)
    }

    override fun turnOff() {
        isOn = false
        stopListening()
        main.removeCallbacks(expireSubtitles)
        translators.values.forEach { it.close() }
        translators.clear()
        tts?.shutdown()
        tts = null
        ttsReady = false
        subtitles.clear()
        hud.setSubtitles(emptyList())
        panel.set(key, null)
        setState("OFF")
    }

    override fun status(): String = "TRANSLATE ${myLanguage.tag} · $state"

    override fun actions(): List<Pair<String, () -> Unit>> = listOf(
        "My language: ${myLanguage.label} (change)" to ::chooseMyLanguage,
        "Speak my words for listeners in: ${listenerLanguage?.label ?: "off"} (change)" to ::chooseListenerLanguage,
        "Read translations aloud to me: ${if (readAloud) "on" else "off"} (change)" to {
            readAloud = !readAloud
            if (readAloud) ensureTts()
        },
        "Speech model: ${model.label} (change)" to ::chooseModel,
        "Microphone: ${microphone.label} (change)" to {
            microphone = if (microphone == Microphone.GLASSES) Microphone.PHONE else Microphone.GLASSES
            restartListening()
        },
        (if (paused) "Resume listening" else "Pause listening") to {
            paused = !paused
            if (paused) stopListening() else startListening()
        },
    )

    override fun release() {
        if (isOn) turnOff()
    }

    // ---------- Preparing: model downloads ----------

    private fun prepare() {
        if (!isOn) return
        val dir = activity.filesDir
        if (!model.isReady(dir)) {
            AlertDialog.Builder(activity)
                .setTitle("Download the speech model?")
                .setMessage("Live translation runs offline, but needs the ${model.label} speech model (Whisper) and " +
                    "the translation models for English, Russian and Chinese (about 30 MB each, Google ML Kit). " +
                    "They are downloaded once. Use Wi-Fi if you can.")
                .setPositiveButton("Download") { _, _ -> downloadModel() }
                .setNegativeButton("Cancel") { _, _ ->
                    turnOff()
                    onChanged()
                }
                .setCancelable(false)
                .show()
            return
        }
        prepareTranslations()
    }

    private fun downloadModel() {
        setState("DOWNLOADING 0%")
        val chosen = model
        thread(name = "whisper-download") {
            try {
                chosen.download(activity.filesDir) { p -> main.post { setState("DOWNLOADING ${(p * 100).toInt()}%") } }
                main.post { prepare() }
            } catch (e: Exception) {
                diagnostics.log("whisper model download failed: $e")
                main.post {
                    toast("Download failed: ${e.message}")
                    turnOff()
                    onChanged()
                }
            }
        }
    }

    /** Downloads (once) and opens the translators to and from the teacher's language. */
    private fun prepareTranslations() {
        if (!isOn) return
        setState("PREPARING")
        val needed = pairsNeeded()
        var remaining = needed.size
        if (remaining == 0) return startListening()
        for (pair in needed) {
            val t = translator(pair)
            t.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener {
                    if (--remaining == 0 && isOn) {
                        if (readAloud || listenerLanguage != null) ensureTts()
                        startListening()
                    }
                }
                .addOnFailureListener { e ->
                    diagnostics.log("translation model download failed: $e")
                    toast("Could not get the translation model (${pair.first.tag}→${pair.second.tag}): ${e.message}")
                    turnOff()
                    onChanged()
                }
        }
    }

    private fun pairsNeeded(): List<Pair<Language, Language>> {
        val mine = myLanguage
        val others = Language.entries.filter { it != mine }.map { it to mine }
        return others + listOfNotNull(listenerLanguage?.takeIf { it != mine }?.let { mine to it })
    }

    private fun translator(pair: Pair<Language, Language>): Translator = translators.getOrPut(pair) {
        Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(pair.first.mlKit).setTargetLanguage(pair.second.mlKit).build())
    }

    // ---------- Listening ----------

    private fun startListening() {
        if (!isOn || paused || listening) return
        val engineFile = model.file(activity.filesDir)
        listening = true
        pieces.clear()
        // Android gives an app silence instead of sound once the screen turns off (measured:
        // silenced within 0.2 s of the 30 s screen timeout), so keep it on while listening
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setState("LOADING")
        worker = thread(name = "whisper") { recognise(engineFile) }
        recorder = thread(name = "microphone") { record() }
    }

    private fun stopListening() {
        listening = false
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        recorder?.interrupt()
        worker?.interrupt()
        recorder = null
        worker = null
        pieces.clear()
        if (isOn) setState(if (paused) "PAUSED" else "STOPPED")
    }

    private fun restartListening() {
        if (!listening) return
        stopListening()
        main.postDelayed({ startListening() }, 300)
    }

    @SuppressLint("MissingPermission") // checked in turnOn()
    private fun record() {
        val rate = 16_000
        val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, rate))
        } catch (e: Exception) {
            diagnostics.log("microphone failed: $e")
            main.post { toast("The microphone could not be opened") }
            return
        }
        chooseMicrophone(record)
        val segmenter = SpeechSegmenter()
        val buffer = ShortArray(rate / 50) // 20 ms
        var lastReport = SystemClock.elapsedRealtime()
        var piecesSinceReport = 0
        try {
            record.startRecording()
            diagnostics.log("translation: recording, source ${record.audioSource}, routed to ${record.routedDevice?.productName} " +
                "(type ${record.routedDevice?.type})")
            while (listening && !Thread.currentThread().isInterrupted) {
                val n = record.read(buffer, 0, buffer.size)
                val now = SystemClock.elapsedRealtime()
                if (now - lastReport >= LEVEL_REPORT_MS) {
                    diagnostics.log("translation: mic peak %.0f, noise %.0f, speech needs %.0f, pieces %d".format(Locale.US,
                        segmenter.takePeak(), segmenter.noiseLevel, segmenter.speechThreshold, piecesSinceReport))
                    lastReport = now
                    piecesSinceReport = 0
                }
                if (n <= 0) continue
                if (speaking) {
                    segmenter.flush() // drop what our own voice started
                    continue
                }
                for (piece in segmenter.feed(buffer, n)) {
                    piecesSinceReport++
                    // Keep up: if recognition falls behind, the oldest waiting piece is dropped
                    while (pieces.size >= MAX_WAITING) pieces.pollFirst()
                    pieces.offerLast(piece)
                }
            }
        } finally {
            record.stop()
            record.release()
        }
    }

    /** The glasses' USB microphone if chosen and plugged in, otherwise the phone's. */
    private fun chooseMicrophone(record: AudioRecord) {
        val audio = activity.getSystemService(AudioManager::class.java)
        val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS)
        val usb = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
        val builtIn = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val device = if (microphone == Microphone.GLASSES) usb ?: builtIn else builtIn
        if (device != null) record.preferredDevice = device
        val used = if (device === usb && usb != null) "glasses (${usb.productName})" else "phone"
        diagnostics.log("translation microphone: $used")
        if (microphone == Microphone.GLASSES && usb == null) main.post { toast("Glasses microphone not found – using the phone's") }
    }

    private fun recognise(file: java.io.File) {
        val engine = WhisperEngine.load(file)
        if (engine == null) {
            main.post {
                toast("The speech model could not be loaded – try downloading it again")
                file.delete()
                turnOff()
                onChanged()
            }
            return
        }
        main.post { setState("LISTENING") }
        val allowed = Language.entries.map { it.whisper }
        try {
            while (listening) {
                val piece = try {
                    pieces.pollFirst(500, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    break
                } ?: continue
                val start = SystemClock.elapsedRealtime()
                val t = engine.transcribe(piece, allowed, THREADS)
                val ms = SystemClock.elapsedRealtime() - start
                if (t == null) {
                    diagnostics.log("translation: Whisper returned nothing for %.1f s of audio (%d ms)".format(Locale.US, piece.size / 16_000f, ms))
                    continue
                }
                if (isHallucination(t)) {
                    diagnostics.log("translation: dropped (no speech %.2f, %d ms)".format(Locale.US, t.noSpeechProbability, ms))
                    continue
                }
                val language = Language.ofWhisper(t.language) ?: continue
                val text = TranscriptFilter.collapseRepeats(t.text)
                diagnostics.log("translation: heard ${language.tag} (language %.2f, words %.2f), %.1f s audio in %d ms".format(Locale.US,
                    t.languageProbability, t.confidence, piece.size / 16_000f, ms))
                diagnostics.log("translation: text \"$text\"")
                val mine = myLanguage
                if (language != mine && !TranscriptFilter.isTrustedForeign(language.whisper, mine.whisper, t.languageProbability, t.confidence)) {
                    // Whisper was guessing: most likely the teacher, or noise – show nothing
                    diagnostics.log("translation: not sure it was ${language.tag} – not shown")
                    continue
                }
                main.post { onHeard(language, text) }
            }
        } finally {
            engine.close()
        }
    }

    /** Whisper invents text for noise or silence; these are its well-known inventions. */
    private fun isHallucination(t: WhisperEngine.Transcript): Boolean {
        if (t.noSpeechProbability > 0.6f) return true
        val text = t.text.lowercase(Locale.ROOT).trim(' ', '.', '!', '?', '…', '。', '！', '？')
        if (text.isEmpty() || text.all { !it.isLetterOrDigit() }) return true
        return HALLUCINATIONS.any { text.contains(it) }
    }

    // ---------- What was heard ----------

    private fun onHeard(language: Language, text: String) {
        if (!isOn) return
        val mine = myLanguage
        if (language != mine) {
            // Someone else: into my language
            translate(language to mine, text) { translated ->
                addSubtitle("${language.tag} › $translated")
                if (readAloud) speak(translated, mine)
            }
        } else {
            // Me: for the listeners, if wanted
            val listeners = listenerLanguage ?: return
            if (listeners == mine) return
            translate(mine to listeners, text) { translated ->
                addSubtitle("YOU › ${listeners.tag}: $translated")
                speak(translated, listeners)
            }
        }
    }

    private fun translate(pair: Pair<Language, Language>, text: String, done: (String) -> Unit) {
        translator(pair).translate(text)
            .addOnSuccessListener {
                diagnostics.log("translation: ${pair.first.tag}→${pair.second.tag} \"$it\"")
                if (isOn) done(it)
            }
            .addOnFailureListener { e -> diagnostics.log("translation failed: $e") }
    }

    private fun addSubtitle(text: String) {
        subtitles.addLast(text to SystemClock.elapsedRealtime())
        while (subtitles.size > MAX_SUBTITLES) subtitles.removeFirst()
        showSubtitles()
    }

    private fun showSubtitles() {
        val lines = subtitles.map { it.first }
        hud.setSubtitles(lines)
        panel.set(key, lines.joinToString("\n").ifEmpty { null })
    }

    // ---------- Speech output ----------

    private fun ensureTts() {
        if (tts != null) return
        tts = TextToSpeech(activity) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (!ttsReady) toast("Text-to-speech is not available on this phone")
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { speaking = true }
                override fun onDone(id: String?) { main.postDelayed({ speaking = isSpeaking }, 300) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { speaking = false }
            })
        }
    }

    /** Through the phone's media output: the glasses' speakers when they are the audio device, else the phone. */
    private fun speak(text: String, language: Language) {
        ensureTts()
        val t = tts ?: return
        if (!ttsReady) return
        if (t.isLanguageAvailable(language.locale) < TextToSpeech.LANG_AVAILABLE) {
            toast("No ${language.label} voice installed (Android settings → Text-to-speech)")
            return
        }
        t.language = language.locale
        t.speak(text, TextToSpeech.QUEUE_ADD, null, "t${SystemClock.elapsedRealtime()}")
    }

    // ---------- Settings ----------

    private fun chooseMyLanguage() {
        val all = Language.entries
        AlertDialog.Builder(activity)
            .setTitle("My language – everything else is translated into it")
            .setSingleChoiceItems(all.map { it.label }.toTypedArray(), all.indexOf(myLanguage)) { d, i ->
                d.dismiss()
                myLanguage = all[i]
                if (listenerLanguage == myLanguage) listenerLanguage = null
                reprepare()
            }
            .show()
    }

    private fun chooseListenerLanguage() {
        val choices = listOf<Language?>(null) + Language.entries.filter { it != myLanguage }
        AlertDialog.Builder(activity)
            .setTitle("Translate what I say for listeners into…")
            .setSingleChoiceItems(choices.map { it?.label ?: "Off" }.toTypedArray(), choices.indexOf(listenerLanguage)) { d, i ->
                d.dismiss()
                listenerLanguage = choices[i]
                reprepare()
            }
            .show()
    }

    private fun chooseModel() {
        val all = WhisperModel.entries
        AlertDialog.Builder(activity)
            .setTitle("Speech model")
            .setSingleChoiceItems(all.map { it.label + if (it.isReady(activity.filesDir)) " ✓" else "" }.toTypedArray(),
                all.indexOf(model)) { d, i ->
                d.dismiss()
                model = all[i]
                reprepare()
            }
            .show()
    }

    /** Settings changed: get any new models, then listen again. */
    private fun reprepare() {
        if (!isOn) return
        stopListening()
        prepare()
    }

    private fun setState(s: String) {
        state = s
        onChanged()
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    private companion object {
        /** The phone has 8 cores; 6 for Whisper leaves room for face recognition. */
        const val THREADS = 6
        const val LEVEL_REPORT_MS = 5000L
        /** Pieces of speech waiting for Whisper; more and the oldest is dropped so subtitles stay current. */
        const val MAX_WAITING = 3
        const val MAX_SUBTITLES = 3
        const val SUBTITLE_MS = 12_000L

        /** Text Whisper is known to produce from silence or noise (learned from subtitled videos). */
        val HALLUCINATIONS = listOf(
            "продолжение следует", "субтитры сделал", "субтитры создавал", "редактор субтитров", "спасибо за просмотр",
            "thank you for watching", "thanks for watching", "please subscribe",
            "字幕由", "请不吝点赞", "谢谢观看", "明镜与点点",
        )
    }
}
