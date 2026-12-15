package com.jim.studentlens.whisper

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The Whisper models the app can use: OpenAI's multilingual models converted
 * by the whisper.cpp project (ggml format, 5-bit quantised), published at
 * huggingface.co/ggerganov/whisper.cpp. Too big to ship in the APK, so they
 * are downloaded once, on request, into the app's private storage.
 */
enum class WhisperModel(val label: String, val fileName: String, val sizeBytes: Long) {
    /** Good enough for clear speech; about 3x faster. */
    BASE("Fast (base, 60 MB)", "ggml-base-q5_1.bin", 59_707_625),
    /** Noticeably better for Russian and Chinese. */
    SMALL("Accurate (small, 190 MB)", "ggml-small-q5_1.bin", 190_085_487),
    ;

    val url: String get() = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/$fileName"

    fun file(dir: File) = File(File(dir, "whisper"), fileName)

    /** Downloaded completely (size checked). */
    fun isReady(dir: File) = file(dir).length() == sizeBytes

    /**
     * Downloads the model into [dir]/whisper (blocking; call on a background thread).
     * [progress] gets 0..1. Throws on failure; a partial file is removed.
     */
    fun download(dir: File, progress: (Float) -> Unit) {
        val target = file(dir)
        target.parentFile!!.mkdirs()
        val part = File(target.path + ".part")
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.instanceFollowRedirects = true
        try {
            if (connection.responseCode != 200) error("HTTP ${connection.responseCode}")
            connection.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(1 shl 16)
                    var done = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        if (done - lastReport > 1_000_000) {
                            lastReport = done
                            progress(done.toFloat() / sizeBytes)
                        }
                    }
                }
            }
            if (part.length() != sizeBytes) error("incomplete download (${part.length()} of $sizeBytes bytes)")
            if (!part.renameTo(target)) error("could not save the model")
            progress(1f)
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            connection.disconnect()
        }
    }
}
