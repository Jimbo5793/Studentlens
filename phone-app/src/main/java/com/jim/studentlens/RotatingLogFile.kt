package com.jim.studentlens

import java.io.File

/**
 * A text log that never grows past about 2 x [maxBytes]: when [file] reaches
 * [maxBytes] it becomes [previous] (replacing the older one) and a fresh file
 * is started. So the latest hours are always there in full detail, and older
 * ones drop off by themselves.
 *
 * Safe to call from several threads.
 */
class RotatingLogFile(
    val file: File,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    val previous = File(file.parentFile, file.nameWithoutExtension + ".1." + file.extension)

    @Synchronized
    fun append(line: String) {
        if (file.length() >= maxBytes) {
            previous.delete()
            file.renameTo(previous)
        }
        file.appendText(line + "\n")
    }

    companion object {
        /** About 7 hours of recognition summaries; two files are kept, so 2 MB at most. */
        const val DEFAULT_MAX_BYTES = 1_000_000L
    }
}
