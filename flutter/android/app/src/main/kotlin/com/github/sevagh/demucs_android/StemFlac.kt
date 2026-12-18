package com.github.sevagh.demucs_android

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import kotlin.math.min

internal object StemFlac {
    private val magic = "fLaC".toByteArray(Charsets.US_ASCII)

    fun write(wave: WavEdit, destination: File) {
        var codec: MediaCodec? = null
        var completed = false
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, wave.rate, wave.channels)
            format.setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL,5)
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC)
            codec = enc
            enc.configure(format,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            BufferedOutputStream(destination.outputStream()).use { output ->
                val info = MediaCodec.BufferInfo()
                val buffer = ByteArray(65536)
                wave.input.seek(wave.start)
                var frame = 0L
                var inputFinished = false
                var outputFinished = false
                var header = false
                var audio = false
                var last = SystemClock.elapsedRealtime()
                while (!outputFinished) {
                    LocalAudio.check()
                    if (!inputFinished) {
                        val index = enc.dequeueInputBuffer(5_000)
                        if (index >= 0) {
                            val input = enc.getInputBuffer(index) ?: throw IOException("FLAC input buffer unavailable.")
                            input.clear()
                            val remaining = wave.frames - frame
                            val time = frame * 1_000_000L / wave.rate
                            if (remaining == 0L) {
                                enc.queueInputBuffer(index,0,0,time,MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputFinished = true
                            } else {
                                val count = min(remaining, min(buffer.size,input.remaining()).toLong() / wave.align).toInt()
                                if (count == 0) throw IOException("FLAC input buffer is too small.")
                                val bytes = count * wave.align
                                wave.input.readFully(buffer,0,bytes)
                                input.put(buffer,0,bytes)
                                enc.queueInputBuffer(index,0,bytes,time,0)
                                frame += count
                            }
                            last = SystemClock.elapsedRealtime()
                        }
                    }
                    val index = enc.dequeueOutputBuffer(info,5_000)
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && !header) {
                        val csd = enc.outputFormat.getByteBuffer("csd-0")?.duplicate()
                        if (csd != null && csd.remaining() >= 42) {
                            val metadata = ByteArray(csd.remaining())
                            csd.get(metadata)
                            if (metadata.startsWithMagic()) {
                                output.write(metadata)
                                header = true
                            }
                        }
                    } else if (index >= 0) {
                        try {
                            val payload = enc.getOutputBuffer(index)
                            if (info.size > 0 && payload != null) {
                                payload.position(info.offset); payload.limit(info.offset + info.size)
                                val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                                val signature = ByteArray(min(4, payload.remaining()))
                                payload.duplicate().get(signature)
                                val fullStream = signature.startsWithMagic()
                                if (config || fullStream && !header) {
                                    if (!header && fullStream && info.size >= 42) {
                                        while (payload.hasRemaining()) {
                                            val n = min(buffer.size, payload.remaining())
                                            payload.get(buffer,0,n); output.write(buffer,0,n)
                                        }
                                        header = true
                                        if (!config) audio = true
                                    }
                                } else if (!config && !fullStream) {
                                    if (!header) throw IOException("FLAC stream metadata is missing. Choose WAV.")
                                    while (payload.hasRemaining()) {
                                        val n = min(buffer.size, payload.remaining())
                                        payload.get(buffer,0,n); output.write(buffer,0,n)
                                    }
                                    audio = true
                                }
                            }
                            outputFinished = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        } finally {
                            enc.releaseOutputBuffer(index,false)
                        }
                        last = SystemClock.elapsedRealtime()
                    }
                    if (SystemClock.elapsedRealtime() - last > 15_000) throw IOException("FLAC encoder stalled. Choose WAV.")
                }
                if (!header || !audio) throw IOException("FLAC encoder returned no audio. Choose WAV.")
            }
            // Android streams can leave total samples as 'unknown'. Fill the exact
            // 36-bit count in the first STREAMINFO block; leave its MD5 unchanged.
            RandomAccessFile(destination,"rw").use { file ->
                val signature = ByteArray(8)
                file.readFully(signature)
                if (!signature.startsWithMagic() || signature[4].toInt() and 127 != 0 ||
                    signature[5] != 0.toByte() || signature[6] != 0.toByte() || signature[7] != 34.toByte()) {
                    throw IOException("The encoder supplied an invalid FLAC header.")
                }
                file.seek(18)
                val rateChannelsBits = file.readLong() and -0x1000000000L
                file.seek(18)
                file.writeLong(rateChannelsBits or wave.frames)
            }
            completed = true
        } catch (e: IllegalStateException) {
            throw IOException("This device couldn't encode FLAC. Choose WAV.",e)
        } finally {
            runCatching { codec?.release() }
            if (!completed) destination.delete()
        }
    }

    private fun ByteArray.startsWithMagic(): Boolean =
        size >= magic.size && magic.indices.all { this[it] == magic[it] }
}
