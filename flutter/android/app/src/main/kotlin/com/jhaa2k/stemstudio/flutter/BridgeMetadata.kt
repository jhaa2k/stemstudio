package com.github.sevagh.demucs_android

import android.content.Context
import android.net.Uri
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal object BridgeMetadata {
    fun demo(context: Context): Uri = Uri.fromFile(StudioDemo.file(context))

    // Use the real decoded stem peaks instead of a decorative or synthetic preview.
    // Sampling 192 small windows keeps load time flat for long tracks.
    fun read(directory: File, names: List<String>): Map<String, Any?> {
        val waves = linkedMapOf<String, List<Double>>()
        for (name in names) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            Wave(File(directory, "$name.wav")).use { wav ->
                val count = min(wav.frames, 192)
                val samples = FloatArray(256)
                waves[name] = List(count) { bucket ->
                    val bucketSize = wav.frames.toLong() / count
                    val at = bucket * wav.frames.toLong() / count + bucketSize / 4
                    val n = min(wav.frames - at.toInt(), min(128, max(1, bucketSize.toInt())))
                    samples.fill(0f)
                    wav.read(at.toInt(), n, samples, 1f)
                    var peak = 0f
                    repeat(n * 2) { peak = max(peak, abs(samples[it])) }
                    peak.coerceIn(0f, 1f).toDouble()
                }
            }
        }
        val stats = StemMixer(directory, names).use { mix ->
            val frames = min(mix.frames, RATE * 30)
            if (frames < RATE * 2) null else {
                val pcm = ShortArray(frames * 2)
                val samples = FloatArray(BLOCK * 2)
                val gains = FloatArray(names.size) { 1f }
                var frame = 0
                while (frame < frames) {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    val n = min(frames - frame, BLOCK)
                    mix.render(frame, n, gains, samples)
                    repeat(n * 2) { i -> pcm[frame * 2 + i] = pcm16(samples[i]) }
                    frame += n
                }
                StudioDsp.analyze(pcm, 2, RATE)
            }
        }
        return mapOf("waveforms" to waves, "bpm" to stats?.bpm?.takeIf { it > 0 },
            "key" to stats?.takeIf { it.harmonic }?.key)
    }
}
