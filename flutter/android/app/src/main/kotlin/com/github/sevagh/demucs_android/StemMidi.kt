package com.github.sevagh.demucs_android

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Estimated monophonic pitch tracking for clear bass or vocal melodies. */
internal object StemMidi {
    private const val DECIMATE = 4
    private const val WINDOW = 640
    private const val HOP = 220
    private const val PPQ = 480
    private data class Note(val start: Int,val end: Int,val pitch: Int,val velocity: Int)

    fun write(waveFile: File, destination: File) {
        val notes = WavEdit(waveFile).use(::estimate)
        if (notes.isEmpty()) throw IOException("No stable melody was detected. Try a clean bass or vocal stem.")
        val stream = ByteArrayOutputStream()
        DataOutputStream(stream).use { out ->
            // 120 BPM. Note ticks map directly to elapsed seconds, not beat snapping.
            out.write(byteArrayOf(0,0xff.toByte(),0x51,3,7,0xa1.toByte(),0x20))
            var position = 0
            notes.forEach { note ->
                val next = max(position,note.start)
                variable(out,next-position)
                out.writeByte(0x90); out.writeByte(note.pitch); out.writeByte(note.velocity)
                position = max(next + 1,note.end)
                variable(out,position-next)
                out.writeByte(0x80); out.writeByte(note.pitch); out.writeByte(0)
            }
            out.write(byteArrayOf(0,0xff.toByte(),0x2f,0))
        }
        DataOutputStream(destination.outputStream().buffered()).use { out ->
            out.writeBytes("MThd"); out.writeInt(6); out.writeShort(0); out.writeShort(1); out.writeShort(PPQ)
            out.writeBytes("MTrk"); out.writeInt(stream.size()); stream.writeTo(out)
        }
    }

    private fun estimate(wav: WavEdit): List<Note> {
        val input = wav.input
        input.seek(wav.start)
        val sampleRate = wav.rate.toDouble() / DECIMATE
        val signal = DoubleArray(WINDOW)
        val centered = DoubleArray(WINDOW)
        val confidence = DoubleArray(WINDOW / 2 + 2)
        val maxLag = min((sampleRate / 42).roundToInt(), confidence.size - 2)
        val minLag = max(2,(sampleRate / 750).roundToInt())
        var unread = wav.frames
        fun take(): Double {
            var sum = 0.0
            val n = min(unread, DECIMATE.toLong()).toInt()
            if (n == 0) return 0.0
            repeat(n) { repeat(wav.channels) { sum += java.lang.Short.reverseBytes(input.readShort()) / 32768.0 } }
            unread -= n
            return sum / (n * wav.channels)
        }
        repeat(WINDOW) { signal[it] = take() }
        var position = 0
        val finish = (wav.frames / DECIMATE).toInt()
        val out = mutableListOf<Note>()
        var note = -1
        var started = 0
        var strength = 0.0
        var consecutive = 0
        fun finishNote(stop: Int) {
            if (note >= 0 && consecutive >= 3) {
                val a = (started * (2 * PPQ) / sampleRate).roundToInt()
                val b = (stop * (2 * PPQ) / sampleRate).roundToInt()
                val velocity = (65 + strength / consecutive * 150).roundToInt().coerceIn(35,110)
                out += Note(a,max(a+1,b),note,velocity)
            }
        }
        while (position < finish) {
            LocalAudio.check()
            val mean = signal.average()
            var energy = 0.0
            for (i in signal.indices) {
                val value = signal[i] - mean
                centered[i] = value
                energy += value * value
            }
            val rms = sqrt(energy / WINDOW)
            var candidate = -1
            if (rms >= 0.006 && maxLag > minLag + 2) {
                var best = 0.0
                for (lag in minLag..maxLag) {
                    var sum = 0.0; var e1 = 0.0; var e2 = 0.0
                    // Normalized cross-correlation, so the shortest strong
                    // periodic peak wins over its later octave aliases.
                    for (i in 0 until WINDOW-lag) {
                        val a = centered[i]; val b = centered[i+lag]
                        sum += a*b; e1 += a*a; e2 += b*b
                    }
                    val corr = sum / sqrt(max(1e-12,e1*e2))
                    confidence[lag] = corr
                    if (corr > best) best = corr
                }
                if (best > 0.70) {
                    val threshold = max(.70,best*.9)
                    for (lag in minLag+1 until maxLag) {
                        val mid = confidence[lag]
                        if (mid < threshold || mid < confidence[lag-1] || mid < confidence[lag+1]) continue
                        val l = confidence[lag-1]; val r = confidence[lag+1]
                        val curvature = l - 2*mid + r
                        val offset = if (curvature == 0.0) 0.0 else (0.5 * (l-r) / curvature).coerceIn(-.5,.5)
                        val hz = sampleRate / (lag + offset)
                        candidate = (69 + 12 * kotlin.math.log2(hz / 440)).roundToInt().coerceIn(0,127)
                        break
                    }
                }
            }
            if (candidate != note) {
                finishNote(position)
                note = candidate
                started = position
                strength = 0.0
                consecutive = 0
            }
            strength += rms
            consecutive++
            position += HOP
            System.arraycopy(signal,HOP,signal,0,WINDOW-HOP)
            for (i in WINDOW-HOP until WINDOW) signal[i] = take()
        }
        finishNote(finish)
        return out
    }

    private fun variable(out: DataOutputStream, delta: Int) {
        require(delta in 0..0x0fffffff)
        var shift = 0
        while (delta ushr (shift + 7) != 0) shift += 7
        while (shift > 0) {
            out.writeByte(((delta ushr shift) and 0x7f) or 0x80)
            shift -= 7
        }
        out.writeByte(delta and 0x7f)
    }
}
