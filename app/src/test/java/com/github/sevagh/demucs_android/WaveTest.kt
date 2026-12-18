package com.github.sevagh.demucs_android

import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class WaveTest {
    private fun fixture(file: File, sample: Float) {
        val buf = ByteBuffer.allocate(72).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(64).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(3).putShort(2).putInt(RATE).putInt(RATE*8)
            .putShort(8).putShort(32).put("fact".toByteArray()).putInt(4).putInt(2)
            .put("data".toByteArray()).putInt(16)
        repeat(4) { buf.putFloat(sample) }
        file.writeBytes(buf.array())
    }
    @Test fun mixIsAlignedAndExportRoundTrips() {
        val dir = kotlin.io.path.createTempDirectory().toFile()
        try {
            fixture(File(dir,"a.wav"),.5f)
            fixture(File(dir,"b.wav"),.25f)
            val pcm = ByteArrayOutputStream()
            StemMixer(dir,listOf("a","b")).use { mixer ->
                assertEquals(2,mixer.frames)
                val out = FloatArray(4)
                mixer.render(0,2,floatArrayOf(0f,1f),out)
                assertArrayEquals(FloatArray(4){.25f},out,0f)
                mixer.write(pcm,floatArrayOf(1f,1f))
            }
            val exported = File(dir,"mix.wav").apply { writeBytes(pcm.toByteArray()) }
            Wave(exported).use {
                assertEquals(2,it.frames)
                val roundtrip = FloatArray(2)
                it.read(1,1,roundtrip,1f)
                assertArrayEquals(floatArrayOf(.75f,.75f),roundtrip,0.0001f)
            }
        } finally { dir.deleteRecursively() }
    }
    @Test fun finalSampleClippingIsBounded() {
        assertEquals(-32768,pcm16(-5f).toInt())
        assertEquals(32767,pcm16(5f).toInt())
        assertEquals(0,pcm16(0f).toInt())
    }
    @Test fun rejectsTruncatedWave() {
        val file = File.createTempFile("bad","wav")
        try {
            fixture(file,.1f)
            file.writeBytes(file.readBytes().copyOf(67))
            assertThrows(IllegalArgumentException::class.java) { Wave(file).close() }
        } finally { file.delete() }
    }
}
