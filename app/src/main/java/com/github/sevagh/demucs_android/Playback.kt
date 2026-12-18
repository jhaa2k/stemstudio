package com.github.sevagh.demucs_android

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File

internal class Playback(private val dir: File, private val stems: List<String>, private val failed: () -> Unit) {
    val frames = Wave(File(dir,"${stems.first()}.wav")).use { it.frames }
    @Volatile var gains = FloatArray(stems.size) { 1f }
    @Volatile var position = 0
        private set
    @Volatile var playing = false
        private set
    private val lock = Any()
    private var generation = 0L
    private var seeking = -1
    private var worker: Thread? = null

    fun move(frame: Int): Unit = synchronized(lock) {
        position = frame.coerceIn(0,frames)
        if (playing) seeking = position
    }

    fun pause(): Unit = synchronized(lock) {
        if (playing) {
            playing = false
            generation++
            seeking = -1
        }
    }

    fun play(): Unit = synchronized(lock) {
        if (!playing) {
            if (position >= frames) position = 0
            seeking = -1
            playing = true
            generation++
            startWorker()
        }
    }

    // Calls are serialized by lock. A quick play after pause is queued for the
    // old worker's finally block, rather than starting a second AudioTrack.
    private fun startWorker() {
        if (worker != null || !playing) return
        val token = generation
        val start = position
        worker = Thread { pump(token,start) }.also { it.start() }
    }

    private fun pump(token: Long, start: Int) {
        var audio: AudioTrack? = null
        var error = false
        try {
            val size = AudioTrack.getMinBufferSize(RATE,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT)
            check(size > 0)
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(size, BLOCK*8)).build()
            audio = track
            check(track.state == AudioTrack.STATE_INITIALIZED)
            StemMixer(dir,stems).use { mixer ->
                val mix = FloatArray(BLOCK*2)
                val samples = ShortArray(BLOCK*2)
                var head = start
                var base = start
                track.play()
                while (true) {
                    val target = synchronized(lock) {
                        if (token != generation || !playing) return
                        seeking.also { seeking = -1 }
                    }
                    if (target >= 0) {
                        track.pause(); track.flush()
                        head = target; base = target; track.play()
                    }
                    if (head >= frames) {
                        synchronized(lock) {
                            if (token == generation && seeking < 0) {
                                position = (base + track.playbackHeadPosition).coerceIn(0,frames)
                                if (position >= frames) {
                                    playing = false
                                    return
                                }
                            }
                        }
                        Thread.sleep(12)
                        continue
                    }
                    val n = minOf(BLOCK,frames-head)
                    mixer.render(head,n,gains,mix)
                    repeat(n*2) { samples[it] = pcm16(mix[it]) }
                    var written = 0
                    while (written < n*2) {
                        if (!synchronized(lock) { playing && token == generation && seeking < 0 }) break
                        val k = track.write(samples,written,n*2-written,AudioTrack.WRITE_BLOCKING)
                        check(k > 0)
                        written += k
                    }
                    head += written/2
                    synchronized(lock) {
                        if (token == generation && seeking < 0) {
                            position = (base + track.playbackHeadPosition).coerceIn(0,frames)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            synchronized(lock) {
                if (token == generation && playing) {
                    playing = false
                    error = true
                }
            }
        } finally {
            try { audio?.release() } finally {
                synchronized(lock) {
                    worker = null
                    startWorker()
                }
            }
            if (error) failed()
        }
    }
}
