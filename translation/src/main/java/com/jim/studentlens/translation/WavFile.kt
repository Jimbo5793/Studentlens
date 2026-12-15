package com.jim.studentlens.translation

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Writes 16 kHz mono 16-bit WAV files: the format the test bench (whisper/bench) reads. */
object WavFile {

    const val SAMPLE_RATE = 16_000

    fun write(file: File, samples: FloatArray) {
        val data = ByteBuffer.allocate(44 + samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(36 + samples.size * 2).put("WAVE".toByteArray())
        data.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1) // PCM, mono
            .putInt(SAMPLE_RATE).putInt(SAMPLE_RATE * 2).putShort(2).putShort(16)
        data.put("data".toByteArray()).putInt(samples.size * 2)
        for (s in samples) data.putShort((s.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        file.parentFile?.mkdirs()
        file.writeBytes(data.array())
    }
}
