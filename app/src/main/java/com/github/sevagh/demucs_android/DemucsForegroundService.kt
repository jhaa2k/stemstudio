package com.github.sevagh.demucs_android

import android.app.*
import android.content.Intent
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.IBinder
import android.os.PowerManager
import android.webkit.MimeTypeMap
import java.io.File
import java.io.IOException
import java.util.UUID
import java.security.MessageDigest

data class SplitState(val working: Boolean = false, val progress: Int = 0, val message: String = "", val revision: Int = 0)

class DemucsAndroidForegroundService : Service() {
    companion object {
        @Volatile var state = SplitState()
            private set
        @Volatile private var active: DemucsAndroidForegroundService? = null
        fun cancel() { active?.cancelJob() }
        const val MODEL = "ggml-model-htdemucs-4s-f16.bin"
        val stems = listOf("vocals", "drums", "bass", "other")
        val types = setOf("wav", "mp3", "flac", "ogg", "opus")
        init { System.loadLibrary("demucs_ndk") }
    }
    @Volatile private var cancelled = false
    override fun onBind(intent: Intent?): IBinder? = null
    private external fun resetInference()
    private external fun stopInference()
    private external fun demucsInference(input: String, model: String, files: Array<String>, out: String): Array<String>?
    private fun cancelJob() {
        cancelled = true
        stopInference()
        state = state.copy(message = "Cancelling…")
    }
    @Suppress("UNUSED_PARAMETER")
    fun inferenceProgressUpdate(progress: Float, internalMessage: String) {
        if (!cancelled && progress.isFinite() && progress >= 0f) {
            val percent = (10 + progress * 85).toInt().coerceIn(state.progress, 95)
            state = state.copy(progress = percent, message = "Separating four tracks…")
        }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (active != null) return START_NOT_STICKY
        val uri = intent?.data ?: run { stopSelf(); return START_NOT_STICKY }
        val label = intent.getStringExtra("title").orEmpty().take(180)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("split", "Music separation", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this,"split").setSmallIcon(R.drawable.brand)
            .setContentTitle("StemStudio is splitting audio").setContentText("Processing on your device")
            .setOngoing(true).setContentIntent(open).build())
        resetInference()
        active = this
        state = state.copy(working = true, progress = 0, message = "Preparing file…")
        Thread {
            val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"StemStudio:split")
            val dir = File(filesDir,"session-" + UUID.randomUUID())
            val input = File(cacheDir, dir.name + "." + extension(uri,label))
            var result = ""
            var saved = false
            try {
                wake.acquire(30 * 60 * 1000L)
                check(filesDir.usableSpace > 380L * 1024 * 1024) { "Free at least 380 MB of storage to split a song." }
                check(input.extension in types) { "Choose an MP3, WAV, FLAC, OGG or Opus audio file." }
                val digest = MessageDigest.getInstance("SHA-256")
                requireNotNull(contentResolver.openInputStream(uri)) { "Couldn't read that file." }.use { source ->
                    input.outputStream().use { out ->
                        val data = ByteArray(65536); var total = 0L
                        while (true) {
                            check(!cancelled) { "Cancelled" }
                            val n = source.read(data)
                            if (n < 0) break
                            total += n
                            check(total <= 80L * 1024 * 1024) { "Choose an audio file smaller than 80 MB." }
                            digest.update(data,0,n)
                            out.write(data,0,n)
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                val prefs = getSharedPreferences("studio",MODE_PRIVATE)
                val previous = prefs.getString("session",null)
                if (hash == prefs.getString("sha256",null) && previous != null && previous.startsWith("session-")) {
                    val cached = runCatching {
                        val sizes = stems.map { Wave(File(File(filesDir,previous),"$it.wav")).use { wave -> wave.frames } }
                        sizes.isNotEmpty() && sizes.first() > 0 && sizes.distinct().size == 1
                    }.getOrDefault(false)
                    if (cached && !cancelled) {
                        result = "Already split · reused four saved tracks"
                        return@Thread
                    }
                }
                val duration = runCatching {
                    val info = MediaMetadataRetriever()
                    try {
                        info.setDataSource(input.path)
                        info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    } finally { info.release() }
                }.getOrNull()
                val memory = ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
                val maxSeconds = if (memory.totalMem < 3L * 1024 * 1024 * 1024) 120 else 300
                if (duration != null) check(duration <= maxSeconds * 1000L) {
                    "On this device, choose a track up to ${maxSeconds / 60} minutes."
                }
                val model = File(filesDir, MODEL)
                if (model.length() != 83994361L) {
                    val tmp = File(filesDir, MODEL + ".part")
                    try {
                        assets.open(MODEL).use { stream -> tmp.outputStream().use { stream.copyTo(it) } }
                        check(tmp.length() == 83994361L && tmp.renameTo(model)) { "Model setup failed. Reinstall the complete APK." }
                    } finally { tmp.delete() }
                }
                check(!cancelled)
                check(dir.mkdir())
                state = state.copy(progress = 8, message = "Loading the offline AI model…")
                demucsInference(input.path,"free-4s",arrayOf(model.path),dir.path)
                    ?: throw IOException("Couldn't split this audio. Try a mono or stereo song under five minutes.")
                check(!cancelled)
                val frames = stems.map { Wave(File(dir,"$it.wav")).use { wave -> wave.frames } }
                check(frames.first() > 0 && frames.distinct().size == 1) { "The split didn't produce four aligned tracks." }
                check(prefs.edit().putString("session",dir.name).putString("title",label).putString("sha256",hash).commit()) { "Couldn't save this session." }
                saved = true
                if (previous != null && previous.startsWith("session-") && previous != dir.name) File(filesDir,previous).deleteRecursively()
                result = "Four stems ready"
            } catch (e: Exception) {
                result = if (cancelled) "Split cancelled" else e.message ?: "Couldn't process that file."
            } finally {
                input.delete()
                if (!saved) dir.deleteRecursively()
                if (wake.isHeld) wake.release()
                state = SplitState(progress = if (saved) 100 else 0, message = result,
                    revision = state.revision + if (saved) 1 else 0)
                active = null
                stopSelf(startId)
            }
        }.start()
        return START_NOT_STICKY
    }
    private fun extension(uri: Uri,label: String): String {
        val suffix = label.substringAfterLast('.', "").lowercase(java.util.Locale.ROOT)
        return if (suffix in types) suffix else MimeTypeMap.getSingleton().getExtensionFromMimeType(contentResolver.getType(uri)) ?: "unknown"
    }
    override fun onDestroy() { if (active === this) cancelJob(); super.onDestroy() }
}
