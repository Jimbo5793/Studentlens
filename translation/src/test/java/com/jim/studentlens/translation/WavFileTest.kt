package com.jim.studentlens.translation

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class WavFileTest {

    @Test
    fun writesTheFormatTheBenchReads() {
        val file = File.createTempFile("clip", ".wav")
        WavFile.write(file, floatArrayOf(0f, 0.5f, -1f))
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(file.readBytes(), 0, 4))
        assertEquals("WAVE", String(file.readBytes(), 8, 4))
        assertEquals(1, b.getShort(22).toInt())        // mono
        assertEquals(16_000, b.getInt(24))             // 16 kHz
        assertEquals(16, b.getShort(34).toInt())       // 16-bit
        assertEquals(6, b.getInt(40))                  // 3 samples
        assertEquals(16383, b.getShort(46).toInt())
        assertEquals(-32767, b.getShort(48).toInt())
        file.delete()
    }
}
