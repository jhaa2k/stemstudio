package com.github.sevagh.demucs_android

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaCodecList
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object StemExports {
    private val stems = listOf("vocals", "bass", "drums", "other")
    private const val CACHE = "stemstudio-exports"
    private const val KEEP_MS = 24 * 60 * 60 * 1000L
    private const val MAX_PCM_SAMPLES = 12_000_000L

    private data class Settings(
        val mode: String, val format: String, val stem: String, val gains: FloatArray,
        val start: Double, val end: Double?, val fadeIn: Double, val fadeOut: Double,
        val normalize: Boolean, val channels: Int, val pitch: Double, val tempo: Double,
        val denoise: Boolean, val bitrate: Int,
    ) {
        companion object {
            fun parse(source: Map<*, *>): Settings {
                fun choice(key: String, default: String, values: Collection<String>): String {
                    val v = source[key] ?: return default
                    require(v is String && v in values) { "Unsupported $key." }
                    return v
                }
                fun number(k: String, def: Double, min: Double, max: Double): Double {
                    val v = source[k] ?: return def
                    require(v is Number && v.toDouble().isFinite() && v.toDouble() in min..max) {
                        "$k must be between $min and $max."
                    }
                    return v.toDouble()
                }
                fun flag(key: String): Boolean {
                    val v = source[key] ?: return false
                    require(v is Boolean) { "$key must be a switch." }
                    return v
                }
                val rawGains = source["gains"] as? Map<*, *> ?: emptyMap<Any, Any>()
                val g = FloatArray(stems.size) { i ->
                    val n = rawGains[stems[i]] ?: 1
                    require(n is Number && n.toDouble().isFinite() && n.toDouble() in 0.0..2.0) {
                        "Stem levels must be between 0 and 200%."
                    }
                    n.toFloat()
                }
                val mode = choice("mode", "mix", listOf("mix", "stem", "zip", "daw", "midi"))
                val selectedStem = choice("stem", if (mode == "midi") "bass" else "vocals", stems)
                return Settings(
                    mode, choice("format", "wav", formats()), selectedStem, g,
                    number("start", 0.0, 0.0, 300.0),
                    source["end"]?.let { number("end", 300.0, 0.0, 300.0) },
                    number("fade_in", 0.0, 0.0, 300.0), number("fade_out", 0.0, 0.0, 300.0),
                    flag("normalize"), if (choice("channels", "stereo", listOf("stereo","mono")) == "mono") 1 else 2,
                    number("pitch", 0.0, -12.0, 12.0), number("tempo", 1.0, 0.5, 2.0), flag("denoise"),
                    number("bitrate", 160.0, 64.0, 320.0).roundToInt() * 1000,
                )
            }
        }
    }

    fun formats(): List<String> {
        val supported = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder }
                .flatMap { it.supportedTypes.asList() }.map { it.lowercase(Locale.ROOT) }.toSet()
        }.getOrDefault(emptySet())
        return buildList {
            add("wav")
            if (MediaFormat.MIMETYPE_AUDIO_AAC in supported) { add("m4a"); add("aac") }
            if (MediaFormat.MIMETYPE_AUDIO_FLAC in supported) add("flac")
        }
    }

    fun mime(name: String): String = when (name.substringAfterLast('.').lowercase(Locale.ROOT)) {
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "zip" -> "application/zip"
        "mid" -> "audio/midi"
        else -> "application/octet-stream"
    }

    private fun cache(context: Context): File = File(context.cacheDir, CACHE)
    private fun cleanup(context: Context) {
        val now = System.currentTimeMillis()
        cache(context).listFiles()?.filter { now - it.lastModified() > KEEP_MS }
            ?.forEach { it.deleteRecursively() }
    }
    private fun cleanTitle(title: String): String =
        title.substringBeforeLast('.').trim().replace(Regex("[^\\p{L}\\p{N} _-]+"), "-")
            .replace(Regex("[ _-]+"), "-").trim('-').take(65).ifBlank { "StemStudio" }

    /** Build privately first; a failed encoder never leaves a public half-written file. */
    fun build(context: Context, directory: File, title: String, options: Map<*, *>, notify: ((Int) -> Unit)? = null): File {
        val s = Settings.parse(options)
        val root = cache(context).also { it.mkdirs() }
        cleanup(context)
        val build = File(root, UUID.randomUUID().toString())
        if (!build.mkdir()) throw IOException("Couldn't create export workspace.")
        val label = cleanTitle(title)
        val suffix = when (s.mode) { "zip", "daw" -> "zip"; "midi" -> "mid"; else -> s.format }
        val name = when (s.mode) { "stem", "midi" -> s.stem; "zip" -> "stems"; "daw" -> "reaper"; else -> "mix" }
        val result = File(build, "$label-$name.$suffix")
        var ok = false
        try {
            notify?.invoke(8)
            StemMixer(directory, stems).use { mixer ->
                val first = (s.start * RATE).roundToInt().coerceAtMost(mixer.frames)
                val last = ((s.end ?: (mixer.frames.toDouble() / RATE)) * RATE).roundToInt()
                    .coerceAtMost(mixer.frames)
                require(first < last) { "Select a non-empty range before exporting." }
                val count = last - first
                val outFrames = (count / s.tempo).roundToInt().coerceAtLeast(1)
                val rawGain = s.gains.copyOf()
                val renderGains: List<FloatArray> = when (s.mode) {
                    "mix" -> listOf(rawGain)
                    "stem", "midi" -> listOf(FloatArray(4) { if (stems[it] == s.stem) rawGain[it] else 0f })
                    else -> rawGain.indices.map { index -> FloatArray(4) { if (index == it) rawGain[it] else 0f } }
                }
                val peak = if (!s.normalize) 1f else renderGains.maxOf { peak(mixer, first, count, it, s.channels) }
                val multiplier = if (s.normalize && peak > 1e-6f) min(10f, 0.96f / peak) else 1f
                val expected = outFrames.toLong() * s.channels * 2
                val scratchBytes = if (s.mode in setOf("zip", "daw")) expected * 5 else expected * 2
                if (build.usableSpace in 1 until (scratchBytes + 8L * 1024 * 1024)) {
                    throw IOException("Not enough storage to export this audio.")
                }
                if ((s.tempo != 1.0 || s.pitch != 0.0) &&
                    max(count.toLong(), max(outFrames.toLong(), (count / Math.pow(2.0,s.pitch / 12)).toLong())) * s.channels > MAX_PCM_SAMPLES) {
                    throw IOException("Trim the selection before applying pitch or speed to this long track.")
                }
                val format = if (s.mode in setOf("daw", "midi")) "wav" else s.format
                val rendered = mutableListOf<File>()
                renderGains.forEachIndexed { i, gain ->
                    val stemName = if (renderGains.size > 1) stems[i] else name
                    val wave = if (suffix == "wav") result else File(build, "$stemName.wav")
                    render(mixer, first, count, gain, multiplier, s, wave)
                    val audio = if (format == "wav") wave else {
                        val encoded = if (suffix in listOf("zip", "mid")) File(build, "$stemName.$format") else result
                        WavEdit(wave).use {
                            when (format) {
                                "m4a" -> AudioExport.aac(it, encoded, s.bitrate)
                                "aac" -> StemAdts.write(it, encoded, s.bitrate)
                                "flac" -> StemFlac.write(it, encoded)
                                else -> error("Unsupported format")
                            }
                        }
                        wave.delete()
                        encoded
                    }
                    rendered += audio
                    notify?.invoke(20 + (70 * (i + 1) / renderGains.size))
                }
                when (s.mode) {
                    "zip", "daw" -> packageArchive(result, rendered, outFrames, s.channels, s.mode == "daw")
                    "midi" -> StemMidi.write(rendered.single(), result)
                }
            }
            if (!result.isFile || result.length() == 0L) throw IOException("No exported audio was created.")
            ok = true
            notify?.invoke(100)
            return result
        } finally {
            if (ok) build.listFiles()?.filter { it != result }?.forEach { it.delete() }
            else build.deleteRecursively()
        }
    }

    private fun peak(mixer: StemMixer, from: Int, count: Int, gains: FloatArray, channels: Int): Float {
        val buf = FloatArray(BLOCK * 2)
        var maxPeak = 0f
        var i = 0
        while (i < count) {
            LocalAudio.check()
            val n = min(BLOCK, count - i)
            mixer.render(from + i,n,gains,buf)
            repeat(n) { j ->
                val l = buf[2 * j]; val r = buf[2 * j + 1]
                val p = if (channels == 1) abs((l + r) * 0.5f) else max(abs(l),abs(r))
                if (p > maxPeak) maxPeak = p
            }
            i += n
        }
        return maxPeak
    }

    private fun render(
        mixer: StemMixer, from: Int, frames: Int, gains: FloatArray, scale: Float,
        s: Settings, file: File
    ) {
        val applyTime = s.pitch != 0.0 || s.tempo != 1.0
        val total = (frames / s.tempo).roundToInt().coerceAtLeast(1)
        val fadeIn = min(total, (s.fadeIn * RATE).roundToInt())
        val fadeOut = min(total, (s.fadeOut * RATE).roundToInt())
        val floats = FloatArray(BLOCK * 2)
        val bytes = ByteBuffer.allocate(BLOCK * 4).order(ByteOrder.LITTLE_ENDIAN)
        val gate = SoftGate()
        fun fadeAt(frame: Int): Float = (if (fadeIn > 0) min(1f, frame.toFloat() / fadeIn) else 1f) *
            (if (fadeOut > 0) min(1f,(total - 1 - frame).toFloat() / fadeOut) else 1f)
        fun inputs(pos: Int, n: Int, put: (Int, Float, Float) -> Unit) {
            LocalAudio.check()
            mixer.render(from + pos, n, gains, floats)
            repeat(n) { index ->
                val l = floats[index * 2]
                val r = floats[index * 2 + 1]
                val gain = scale * if (s.denoise) gate.level(max(abs(l), abs(r))) else 1f
                put(pos + index,l * gain,r * gain)
            }
        }
        BufferedOutputStream(file.outputStream()).use { out ->
            writeHeader(out, total,s.channels)
            if (applyTime) {
                val samples = ShortArray(frames * s.channels)
                var pos = 0
                while (pos < frames) {
                    val count = min(BLOCK, frames - pos)
                    inputs(pos,count) { i,l,r ->
                        if (s.channels == 1) samples[i] = pcm16((l + r) * 0.5f)
                        else { samples[2 * i] = pcm16(l); samples[2 * i + 1] = pcm16(r) }
                    }
                    pos += count
                }
                val adjusted = StudioDsp.pitchSpeed(samples,s.channels,RATE,s.pitch,s.tempo)
                pos = 0
                while (pos < total) {
                    LocalAudio.check()
                    val count = min(BLOCK,total - pos)
                    bytes.clear()
                    repeat(count) { j ->
                        val i = pos + j
                        val fade = fadeAt(i)
                        repeat(s.channels) { ch ->
                            val sample = adjusted.getOrElse(i * s.channels + ch) { 0 }
                            bytes.putShort((sample * fade).roundToInt().toShort())
                        }
                    }
                    out.write(bytes.array(),0,count * s.channels * 2)
                    pos += count
                }
            } else {
                var pos = 0
                while (pos < frames) {
                    val count = min(BLOCK, frames - pos)
                    bytes.clear()
                    inputs(pos,count) { i,l,r ->
                        val fade = fadeAt(i)
                        if (s.channels == 1) bytes.putShort(pcm16((l+r) * 0.5f * fade))
                        else { bytes.putShort(pcm16(l * fade)); bytes.putShort(pcm16(r * fade)) }
                    }
                    out.write(bytes.array(),0,count * s.channels * 2)
                    pos += count
                }
            }
        }
    }

    /** Simple soft noise gate (not spectral restoration). */
    private class SoftGate {
        private var envelope = 0f
        private var gain = 1f
        fun level(level: Float): Float {
            envelope += (level - envelope) * if (level > envelope) 0.008f else 0.00065f
            val destination = if (envelope >= 0.006f) 1f else (0.18f + envelope * 137f).coerceAtMost(1f)
            gain += (destination - gain) * if (destination > gain) 0.018f else 0.0005f
            return gain
        }
    }

    private fun writeHeader(out: OutputStream, frames: Int, channels: Int) {
        val bytes = frames * channels * 2
        out.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(bytes + 36).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(channels.toShort()).putInt(RATE)
            .putInt(RATE * channels * 2).putShort((channels * 2).toShort()).putShort(16)
            .put("data".toByteArray()).putInt(bytes).array())
    }

    private fun packageArchive(dest: File, rendered: List<File>, frames: Int, channels: Int, daw: Boolean) {
        ZipOutputStream(BufferedOutputStream(dest.outputStream())).use { zip ->
            zip.setLevel(1)
            rendered.forEach { audio ->
                LocalAudio.check()
                zip.putNextEntry(ZipEntry(audio.name))
                audio.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            if (daw) {
                fun text(name: String, contents: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(contents.toByteArray(Charsets.UTF_8))
                    zip.closeEntry()
                }
                val duration = String.format(Locale.ROOT, "%.8f", frames.toDouble() / RATE)
                text("StemStudio.rpp", buildString {
                    appendLine("<REAPER_PROJECT 0.1 \"7.0/win64\" 0")
                    appendLine("  TEMPO 120 4 4")
                    rendered.forEachIndexed { i, audio ->
                        val id = UUID.randomUUID().toString()
                        appendLine("  <TRACK {$id}")
                        appendLine("    NAME \"${stems[i]}\"")
                        appendLine("    VOLPAN 1 0 -1 -1 1")
                        appendLine("    MUTESOLO 0 0 0")
                        appendLine("    TRACKID {$id}")
                        appendLine("    <ITEM")
                        appendLine("      POSITION 0")
                        appendLine("      LENGTH $duration")
                        appendLine("      SOFFS 0")
                        appendLine("      PLAYRATE 1 1 0 -1 0 0.0025")
                        appendLine("      <SOURCE WAVE")
                        appendLine("        FILE \"${audio.name}\"")
                        appendLine("      >")
                        appendLine("    >")
                        appendLine("  >")
                    }
                    appendLine(">")
                })
                text("stems.xml", buildString {
                    appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                    appendLine("<stemstudio sampleRate=\"$RATE\" channels=\"$channels\" frames=\"$frames\">")
                    rendered.forEachIndexed { i, audio ->
                        appendLine("  <track name=\"${stems[i]}\" file=\"${audio.name}\" positionFrames=\"0\"/>")
                    }
                    appendLine("</stemstudio>")
                })
                text("README.txt", "Extract all files to the same folder. Open StemStudio.rpp in REAPER, or import all WAV files at 00:00 in your DAW. stems.xml is a simple stem manifest, not AAF.\n")
            }
        }
    }

    fun publish(context: Context, file: File): Uri? {
        if (Build.VERSION.SDK_INT < 29) return null
        val resolver = context.contentResolver
        // Audio belongs in Music. ZIP and MIDI use the Downloads collection.
        val audio = file.extension.lowercase(Locale.ROOT) in setOf("wav", "flac", "m4a", "aac")
        val collection = if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,file.name)
            put(MediaStore.MediaColumns.MIME_TYPE,mime(file.name))
            put(MediaStore.MediaColumns.RELATIVE_PATH,if (audio) "Music/StemStudio/" else "Download/StemStudio/")
            put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri = resolver.insert(collection,values) ?: throw IOException("Couldn't create a public file.")
        try {
            val output = resolver.openOutputStream(uri,"w") ?: throw IOException("Couldn't open the public file.")
            output.use { dst -> file.inputStream().use { src -> src.copyTo(dst) } }
            val complete = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) }
            if (resolver.update(uri, complete, null, null) != 1) throw IOException("Couldn't finish saving audio.")
            return uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri,null,null) }
            throw e
        }
    }

    fun share(context: Context, file: File): Intent {
        require(file.parentFile?.parentFile?.canonicalFile == cache(context).canonicalFile && file.isFile)
        val uri = Uri.Builder().scheme("content").authority("${context.packageName}.stemshare")
            .appendPath(file.parentFile!!.name).appendPath(file.name).build()
        val direct = Intent(Intent.ACTION_SEND).apply {
            type = mime(file.name)
            putExtra(Intent.EXTRA_STREAM,uri)
            clipData = ClipData.newRawUri(file.name,uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(direct, "Share export")
    }
}
