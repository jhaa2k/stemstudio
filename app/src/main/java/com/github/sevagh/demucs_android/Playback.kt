package com.github.sevagh.demucs_android

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.File

internal class Playback(private val dir: File, private val stems: List<String>, private val failed: () -> Unit) {
    val frames = Wave(File(dir,"${stems.first()}.wav")).use { it.frames }
    @Volatile var gains = FloatArray(stems.size) { 1f }
    @Volatile private var seek = -1
    @Volatile var position = 0
        private set
    @Volatile var playing = false
        private set
    private var worker: Thread? = null
    fun move(frame: Int) {
        position = frame.coerceIn(0,frames)
        if (playing) seek = position
    }
    fun pause() { playing = false }
    fun play() {
        if (worker?.isAlive == true) return
        if (position >= frames) position = 0
        seek = -1
        playing = true
        worker = Thread {
            var audio: AudioTrack? = null
            try {
                val size = AudioTrack.getMinBufferSize(RATE,AudioFormat.CHANNEL_OUT_STEREO,AudioFormat.ENCODING_PCM_16BIT)
                val track = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(maxOf(size, BLOCK*8)).build()
                audio = track
                check(track.state == AudioTrack.STATE_INITIALIZED)
                StemMixer(dir,stems).use { mixer ->
                    val mix = FloatArray(BLOCK*2)
                    val samples = ShortArray(BLOCK*2)
                    var head = position
                    var base = head
                    track.play()
                    while (playing) {
                        val target = seek
                        if (target >= 0) {
                            seek = -1
                            track.pause(); track.flush()
                            head = target; base = target; track.play()
                        }
                        if (head >= frames) {
                            position = (base + track.playbackHeadPosition).coerceIn(0,frames)
                            if (position >= frames) break
                            Thread.sleep(12)
                            continue
                        }
                        val n = minOf(BLOCK,frames-head)
                        mixer.render(head,n,gains,mix)
                        repeat(n*2) { samples[it] = pcm16(mix[it]) }
                        var written = 0
                        while (written < n*2 && playing && seek < 0) {
                            val k = track.write(samples,written,n*2-written,AudioTrack.WRITE_BLOCKING)
                            check(k > 0)
                            written += k
                        }
                        head += written/2
                        if (seek < 0) position = (base + track.playbackHeadPosition).coerceIn(0,frames)
                    }
                }
            } catch (_: Exception) { failed() }
            finally { audio?.release(); playing = false }
        }.also { it.start() }
    }
}
