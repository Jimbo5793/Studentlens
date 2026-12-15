package com.jim.studentlens.translation

import android.annotation.SuppressLint
import android.content.Context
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
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.jim.studentlens.whisper.WhisperEngine
import com.jim.studentlens.whisper.WhisperModel
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Live translation, start to finish, with nothing about screens or glasses:
 *
 *   microphone -> SpeechSegmenter (pieces of speech)
 *     -> Whisper (speech_engine.cpp: language among the candidates, then text)
 *     -> TranscriptFilter (noise, loops, own speech or someone else's)
 *     -> ML Kit translation -> [Event]s (subtitles), optionally read aloud
 *
 * The app shows the events; everything else happens here. Before [start], the
 * Whisper model must be downloaded (WhisperModel.download) and the microphone
 * permission granted. Audio lives only until transcribed – unless test-clip
 * recording is on ([Settings.clipLabel]), which saves each piece as a WAV file
 * for the test bench in the app's own folder.
 *
 * Call [start], [stop] and [release] on the main thread; events arrive on it.
 */
class LiveTranslator(private val context: Context, private val log: (String) -> Unit) {

    enum class Microphone { GLASSES, PHONE }

    data class Settings(
        /** The teacher's language: everything else is translated into it. */
        val mine: Language,
        /** Languages to listen for, [mine] included (all three, or a pair). */
        val candidates: List<Language>,
        /** Translate the teacher's own words into this for listeners and read them aloud (null = off). */
        val listeners: Language?,
        /** Read translations aloud to the teacher. */
        val readAloud: Boolean,
        val model: WhisperModel,
        val microphone: Microphone,
        /** Write what was heard into the log (for debugging only: it is personal). */
        val logText: Boolean,
        /** Non-null: save every piece of speech as a test clip named "<label>_…wav". */
        val clipLabel: String? = null,
    )

    sealed interface Event {
        /** Short state for the status line: "PREPARING", "LISTENING", … */
        data class Status(val text: String) : Event
        /** One line to show, e.g. "RU › Hello, my name is Anna". */
        data class Subtitle(val text: String) : Event
        /** Something went wrong; when [fatal], translation has stopped. */
        data class Problem(val message: String, val fatal: Boolean) : Event
        data class ClipSaved(val file: File) : Event
    }

    /** Receives events on the main thread. */
    var onEvent: ((Event) -> Unit)? = null

    var isRunning = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private var settings: Settings? = null
    @Volatile private var listening = false
    /** Set while our own voice speaks, so it isn't heard and translated again. */
    @Volatile private var speaking = false
    private var recorder: Thread? = null
    private var worker: Thread? = null
    private val pieces = LinkedBlockingDeque<Piece>()
    private val translators = HashMap<Pair<Language, Language>, Translator>()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    /** Incremented on every start/stop, so late callbacks from an old run are ignored. */
    private var run = 0

    fun start(settings: Settings) {
        stop()
        this.settings = settings
        isRunning = true
        val thisRun = ++run
        emit(Event.Status("PREPARING"))
        if (settings.readAloud || settings.listeners != null) startTts()
        // Translation models first (downloaded once), then listen
        val pairs = settings.candidates.filter { it != settings.mine }.map { it to settings.mine } +
            listOfNotNull(settings.listeners?.takeIf { it != settings.mine }?.let { settings.mine to it })
        var remaining = pairs.size
        if (remaining == 0) return listen(settings)
        for (pair in pairs) {
            translator(pair).downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener { if (run == thisRun && --remaining == 0) listen(settings) }
                .addOnFailureListener { e ->
                    if (run != thisRun) return@addOnFailureListener
                    log("translation: model ${pair.first.tag}→${pair.second.tag} failed: $e")
                    fail("Could not get the ${pair.first.label}→${pair.second.label} translation model: ${e.message}")
                }
        }
    }

    fun stop() {
        run++
        listening = false
        recorder?.interrupt()
        worker?.interrupt()
        recorder = null
        worker = null
        pieces.clear()
        if (isRunning) emit(Event.Status("OFF"))
        isRunning = false
    }

    fun release() {
        stop()
        translators.values.forEach { it.close() }
        translators.clear()
        tts?.shutdown()
        tts = null
    }

    // ---------- Listening ----------

    private fun listen(s: Settings) {
        listening = true
        pieces.clear()
        emit(Event.Status("LOADING"))
        val file = s.model.file(context.filesDir)
        worker = thread(name = "whisper") { recognise(s, file) }
        recorder = thread(name = "microphone") { record(s) }
    }

    @SuppressLint("MissingPermission") // the app checks it before start()
    private fun record(s: Settings) {
        val rate = WavFile.SAMPLE_RATE
        val minBuffer = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val record = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, rate))
        } catch (e: Exception) {
            log("translation: microphone failed: $e")
            main.post { fail("The microphone could not be opened") }
            return
        }
        chooseMicrophone(record, s.microphone)
        val segmenter = SpeechSegmenter()
        val buffer = ShortArray(rate / 50) // 20 ms
        var lastReport = SystemClock.elapsedRealtime()
        var found = 0
        try {
            record.startRecording()
            log("translation: listening on ${record.routedDevice?.productName} (type ${record.routedDevice?.type})")
            while (listening && !Thread.currentThread().isInterrupted) {
                val n = record.read(buffer, 0, buffer.size)
                val now = SystemClock.elapsedRealtime()
                if (now - lastReport >= LEVEL_REPORT_MS) {
                    // Numbers only: shows whether the microphone hears anything (0 = Android silenced it)
                    log("translation: mic peak %.0f, noise %.0f, pieces %d".format(Locale.US, segmenter.takePeak(), segmenter.noiseLevel, found))
                    lastReport = now
                    found = 0
                }
                if (n <= 0) continue
                if (speaking) {
                    segmenter.flush() // what our own voice started
                    continue
                }
                for (piece in segmenter.feed(buffer, n)) {
                    found++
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

    /** The glasses' USB microphone if wanted and plugged in, otherwise the phone's. */
    private fun chooseMicrophone(record: AudioRecord, wanted: Microphone) {
        val inputs = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_INPUTS)
        val usb = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
        val builtIn = inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        val device = if (wanted == Microphone.GLASSES) usb ?: builtIn else builtIn
        if (device != null) record.preferredDevice = device
        if (wanted == Microphone.GLASSES && usb == null) main.post { emit(Event.Problem("Glasses microphone not found – using the phone's", fatal = false)) }
    }

    private fun recognise(s: Settings, file: File) {
        val engine = WhisperEngine.load(file, THREADS)
        if (engine == null) {
            main.post { fail("The speech model could not be loaded – download it again in the translation options") }
            return
        }
        main.post { if (listening) emit(Event.Status("LISTENING")) }
        val languages = (listOf(s.mine) + s.candidates.filter { it != s.mine }).map { it.whisper }
        var clipNumber = 0
        try {
            while (listening) {
                val piece = try {
                    pieces.pollFirst(500, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    break
                } ?: continue
                s.clipLabel?.let { label -> saveClip(label, ++clipNumber, piece.audio) }
                // Every piece gets its own language check. Making a piece that continues a cut one keep
                // that language broke conversations: turns change without a pause, so whole exchanges
                // became "continued" and Russian was forced into English ("вы преподаватель?" -> "you
                // are a supervisor") and English into Russian (garbage)
                val heard = engine.hear(piece.audio, languages) ?: continue
                val language = Language.ofWhisper(heard.language)
                val decision = TranscriptFilter.decide(language, heard.text, heard.wordConfidence, s.mine)
                log("translation: %.1f s%s in %d ms (detector %d ms) → %s, words %.2f, detector %s → %s".format(Locale.US,
                    piece.audio.size / WavFile.SAMPLE_RATE.toFloat(), if (piece.continued) " (continued)" else "", heard.ms, heard.detectorMs, language?.tag ?: heard.language,
                    heard.wordConfidence, heard.detector.entries.joinToString { "${it.key} %.2f".format(Locale.US, it.value) },
                    decision::class.simpleName))
                if (s.logText) log("translation: text \"${heard.text}\"")
                main.post { act(s, decision) }
            }
        } finally {
            engine.close()
        }
    }

    private fun saveClip(label: String, n: Int, piece: FloatArray) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(context.getExternalFilesDir("testclips"), "${label}_phone_${stamp}_$n.wav")
        try {
            WavFile.write(file, piece)
            main.post { emit(Event.ClipSaved(file)) }
        } catch (e: Exception) {
            log("translation: could not save a test clip: $e")
        }
    }

    // ---------- What to do with it ----------

    private fun act(s: Settings, decision: Decision) {
        if (!listening) return
        when (decision) {
            is Decision.Drop -> Unit
            is Decision.Foreign -> translate(decision.language to s.mine, decision.text) { translated ->
                emit(Event.Subtitle("${decision.language.tag} › $translated"))
                if (s.readAloud) speak(translated, s.mine)
            }
            is Decision.Own -> {
                val listeners = s.listeners ?: return
                if (listeners == s.mine) return
                translate(s.mine to listeners, decision.text) { translated ->
                    emit(Event.Subtitle("YOU › ${listeners.tag}: $translated"))
                    speak(translated, listeners)
                }
            }
        }
    }

    private fun translator(pair: Pair<Language, Language>): Translator = translators.getOrPut(pair) {
        Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(pair.first.mlKit).setTargetLanguage(pair.second.mlKit).build())
    }

    private fun translate(pair: Pair<Language, Language>, text: String, done: (String) -> Unit) {
        val thisRun = run
        translator(pair).translate(text)
            .addOnSuccessListener { if (run == thisRun && listening) done(it) }
            .addOnFailureListener { e -> log("translation: ${pair.first.tag}→${pair.second.tag} failed: $e") }
    }

    // ---------- Speech output ----------

    private fun startTts() {
        if (tts != null) return
        tts = TextToSpeech(context) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (!ttsReady) emit(Event.Problem("Text-to-speech is not available on this phone", fatal = false))
        }.apply {
            setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { speaking = true }
                override fun onDone(id: String?) { main.postDelayed({ speaking = tts?.isSpeaking == true }, 300) }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { speaking = false }
            })
        }
    }

    /** Through the phone's media output: the glasses' speakers when they are the audio device. */
    private fun speak(text: String, language: Language) {
        val t = tts ?: return startTts()
        if (!ttsReady) return
        if (t.isLanguageAvailable(language.locale) < TextToSpeech.LANG_AVAILABLE) {
            emit(Event.Problem("No ${language.label} voice installed (Android settings → Text-to-speech)", fatal = false))
            return
        }
        t.language = language.locale
        t.speak(text, TextToSpeech.QUEUE_ADD, null, "t${SystemClock.elapsedRealtime()}")
    }

    private fun fail(message: String) {
        emit(Event.Problem(message, fatal = true))
        stop()
    }

    private fun emit(e: Event) {
        onEvent?.invoke(e)
    }

    private companion object {
        /** The phone has 8 cores; 6 for Whisper leaves room for face recognition. */
        const val THREADS = 6
        /** Pieces waiting for Whisper; beyond this the oldest is dropped so subtitles stay current. */
        const val MAX_WAITING = 3
        const val LEVEL_REPORT_MS = 5000L
    }
}
