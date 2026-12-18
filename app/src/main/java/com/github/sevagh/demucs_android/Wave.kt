package com.github.sevagh.demucs_android

import java.io.Closeable
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

internal const val RATE = 44100
internal const val BLOCK = 1024
internal class Wave(file: File) : Closeable {
    private val source = RandomAccessFile(file, "r")
    private var format = 0
    private var bytes = 0
    private var data = 0L
    val frames: Int
    private val buffer = ByteArray(BLOCK * 8)
    init {
        try {
            require(four() == "RIFF"); u32(); require(four() == "WAVE")
            var count = 0L
            while (source.filePointer + 8 <= source.length()) {
                val id = four()
                val size = u32()
                val start = source.filePointer
                require(size <= source.length() - start)
                if (id == "fmt ") {
                    require(size >= 16)
                    format = u16(); require(u16() == 2 && u32() == RATE.toLong())
                    u32(); val align = u16(); bytes = u16() / 8
                    if (format == 65534 && size >= 40) {
                        source.seek(start + 24); format = u16()
                    }
                    require(align == bytes * 2 && ((format == 1 && bytes == 2) || (format == 3 && bytes == 4)))
                } else if (id == "data") {
                    require(bytes > 0 && size % (bytes * 2) == 0L)
                    data = start
                    count = size / (bytes * 2)
                    break
                }
                source.seek(start + size + (size and 1))
            }
            require(count in 1L..(RATE * 300L + 16))
            frames = count.toInt()
        } catch (e: Exception) {
            source.close(); throw e
        }
    }
    private fun four(): String = ByteArray(4).also(source::readFully).toString(Charsets.US_ASCII)
    private fun u16(): Int = java.lang.Short.reverseBytes(source.readShort()).toInt() and 65535
    private fun u32(): Long = Integer.reverseBytes(source.readInt()).toLong() and 0xffffffffL
    fun read(frame: Int, count: Int, into: FloatArray, gain: Float) {
        if (gain == 0f) return
        require(frame >= 0 && count in 0..BLOCK && count <= frames - frame)
        source.seek(data + frame.toLong() * bytes * 2)
        source.readFully(buffer, 0, count * bytes * 2)
        val b = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
        repeat(count * 2) { i ->
            val value = if (format == 3) b.float else b.short.toFloat() / 32768f
            if (value.isFinite()) into[i] += value * gain
        }
    }
    override fun close() = source.close()
}

internal class StemMixer(dir: File, stems: List<String>) : Closeable {
    private val sources = mutableListOf<Wave>()
    val frames: Int
    init {
        try {
            stems.forEach { sources += Wave(File(dir,"$it.wav")) }
            frames = sources.first().frames
            require(sources.all { it.frames == frames })
        } catch (e: Exception) { close(); throw e }
    }
    fun render(frame: Int, count: Int, gains: FloatArray, mix: FloatArray) {
        mix.fill(0f)
        sources.forEachIndexed { i, wave -> wave.read(frame,count,mix,gains[i]) }
    }
    fun write(out: OutputStream, gains: FloatArray) {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36+frames*4).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(2).putInt(RATE).putInt(RATE*4)
            .putShort(4).putShort(16).put("data".toByteArray()).putInt(frames*4)
        out.write(h.array())
        val data = ByteBuffer.allocate(BLOCK*4).order(ByteOrder.LITTLE_ENDIAN)
        val mix = FloatArray(BLOCK*2)
        var pos = 0
        while (pos < frames) {
            val n = minOf(BLOCK,frames-pos)
            render(pos,n,gains,mix)
            data.clear()
            repeat(n*2) { data.putShort(pcm16(mix[it])) }
            out.write(data.array(),0,n*4)
            pos += n
        }
    }
    override fun close() = sources.forEach(Wave::close)
}
internal fun pcm16(value: Float): Short = (value.coerceIn(-1f,1f) * if (value < 0) 32768f else 32767f).roundToInt().toShort()
