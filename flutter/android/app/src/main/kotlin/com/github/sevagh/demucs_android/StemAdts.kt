package com.github.sevagh.demucs_android

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Wrap platform AAC-LC packets in ADTS; the AAC payload is encoded once. */
internal object StemAdts {
    private val rates = listOf(96000,88200,64000,48000,44100,32000,24000,22050,16000,12000,11025,8000,7350)

    fun write(wave: WavEdit, output: File, bitrate: Int) {
        val intermediate = File.createTempFile("adts-source-", ".m4a", output.parentFile)
        val extractor = MediaExtractor()
        var ok = false
        try {
            AudioExport.aac(wave, intermediate, bitrate)
            extractor.setDataSource(intermediate.path)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC
            } ?: throw IOException("This device did not encode an AAC-LC track.")
            val format = extractor.getTrackFormat(track)
            val rate = rates.indexOf(format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            val ch = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (rate < 0 || ch !in 1..2) throw IOException("The AAC stream can't be written as ADTS.")
            extractor.selectTrack(track)
            var written = 0
            val payload = ByteBuffer.allocate(8192)
            BufferedOutputStream(output.outputStream()).use { out ->
                while (true) {
                    LocalAudio.check()
                    payload.clear()
                    val bytes = extractor.readSampleData(payload,0)
                    if (bytes < 0) break
                    if (bytes !in 1..8184) throw IOException("Invalid AAC frame length.")
                    val length = bytes + 7
                    val header = byteArrayOf(
                        0xff.toByte(), 0xf1.toByte(),
                        ((1 shl 6) or (rate shl 2) or (ch shr 2)).toByte(),
                        (((ch and 3) shl 6) or (length shr 11)).toByte(),
                        ((length shr 3) and 255).toByte(),
                        (((length and 7) shl 5) or 0x1f).toByte(),
                        0xfc.toByte()
                    )
                    out.write(header)
                    out.write(payload.array(),0,bytes)
                    written++
                    if (!extractor.advance()) break
                }
            }
            if (written == 0) throw IOException("No AAC frames were exported.")
            ok = true
        } finally {
            extractor.release()
            intermediate.delete()
            if (!ok) output.delete()
        }
    }
}
