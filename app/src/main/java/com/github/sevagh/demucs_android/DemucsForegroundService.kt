package com.github.sevagh.demucs_android

import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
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
        init { System.loadLibrary("demucs_ndk") }
    }
    @Volatile private var cancelled = false
    @Volatile private var worker: Thread? = null
    override fun onBind(intent: Intent?): IBinder? = null
    private external fun resetInference()
    private external fun stopInference()
    private external fun demucsInference(input: String, model: String, files: Array<String>, out: String): Array<String>?
    private fun cancelJob() {
        cancelled = true
        stopInference()
        worker?.interrupt()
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
        val thread = Thread {
            val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"StemStudio:split")
            val dir = File(filesDir,"session-" + UUID.randomUUID())
            val input = File(cacheDir, dir.name + ".audio")
            val pcm = File(cacheDir, dir.name + ".wav")
            var result = ""
            var saved = false
            try {
                wake.acquire(30 * 60 * 1000L)
                check(cacheDir.usableSpace > 16L * 1024 * 1024) { "Free some storage to read the song." }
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
                val memory = ActivityManager.MemoryInfo().also { getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
                val maxSeconds = if (memory.totalMem < 3L * 1024 * 1024 * 1024) 120 else 300
                state = state.copy(progress = 3, message = "Decoding audio on this device…")
                LocalAudio.decodeLocal(input, pcm, maxSeconds + 1)
                check(!cancelled)
                val seconds = WavEdit(pcm).use {
                    check(it.frames <= maxSeconds.toLong() * it.rate) {
                        "On this device, choose a track up to ${maxSeconds / 60} minutes."
                    }
                    check(it.frames >= it.rate / 10) { "Choose an audio clip at least 0.1 seconds long." }
                    it.frames.toDouble() / it.rate
                }
                input.delete()
                val model = File(filesDir, MODEL)
                val needBytes = (seconds * 44100 * 2 * 4 * 4).toLong() + 16L * 1024 * 1024 +
                    if (model.length() == 83994361L) 0L else 83994361L
                check(filesDir.usableSpace > needBytes) {
                    "Free ${(needBytes + 1048575L) / 1048576L} MB of storage to split this song."
                }
                if (model.length() != 83994361L) {
                    val tmp = File(filesDir, MODEL + ".part")
                    try {
                        assets.open(MODEL).use { stream -> tmp.outputStream().use { LocalAudio.copy(stream,it,83994361L) } }
                        check(tmp.length() == 83994361L && tmp.renameTo(model)) { "Model setup failed. Reinstall the complete APK." }
                    } finally { tmp.delete() }
                }
                check(!cancelled)
                check(dir.mkdir())
                state = state.copy(progress = 8, message = "Loading the offline AI model…")
                demucsInference(pcm.path,"free-4s",arrayOf(model.path),dir.path)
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
            } catch (_: OutOfMemoryError) {
                result = "Not enough memory to split this song. Try a shorter clip."
            } finally {
                input.delete()
                pcm.delete()
                if (!saved) dir.deleteRecursively()
                if (wake.isHeld) wake.release()
                state = SplitState(progress = if (saved) 100 else 0, message = result,
                    revision = state.revision + if (saved) 1 else 0)
                worker = null
                active = null
                stopSelf(startId)
            }
        }
        worker = thread
        thread.start()
        return START_NOT_STICKY
    }
    override fun onDestroy() { if (active === this) cancelJob(); super.onDestroy() }
}
