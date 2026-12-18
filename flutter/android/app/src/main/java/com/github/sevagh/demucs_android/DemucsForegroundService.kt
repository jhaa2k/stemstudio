package com.github.sevagh.demucs_android

import android.app.*
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
        private const val CANCEL_ACTION = "com.jhaa2k.stemstudio.CANCEL_SPLIT"
        private const val NOTIFICATION_ID = 1
        const val MODEL = "ggml-model-htdemucs-4s-f16.bin"
        val stems = listOf("vocals", "drums", "bass", "other")
        init { System.loadLibrary("demucs_ndk") }
    }
    @Volatile private var cancelled = false
    @Volatile private var worker: Thread? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var notifyProgress: Runnable? = null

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
        if (intent?.action == CANCEL_ACTION) {
            if (active === this) cancelJob() else stopSelf()
            return START_NOT_STICKY
        }
        if (active != null) return START_NOT_STICKY
        val uri = intent?.data ?: run { stopSelf(); return START_NOT_STICKY }
        val label = intent.getStringExtra("title").orEmpty().take(180)
        val manager = requireNotNull(getSystemService(NotificationManager::class.java))
        manager.createNotificationChannel(NotificationChannel("split", "Music separation", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, com.jhaa2k.stemstudio.flutter.MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 1,
            Intent(this, DemucsAndroidForegroundService::class.java).setAction(CANCEL_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        fun notification(progress: Int, text: String): Notification =
            Notification.Builder(this, "split").setSmallIcon(R.drawable.brand)
                .setContentTitle("StemStudio is splitting audio")
                .setContentText(text).setOnlyAlertOnce(true)
                .setProgress(100, progress, progress == 0).setOngoing(true)
                .setContentIntent(open)
                .addAction(Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel),
                    "Cancel", cancel).build())
                .build()
        startForeground(NOTIFICATION_ID, notification(0, "Processing on your device"))
        var previous: Pair<Int,String>? = null
        notifyProgress?.let(mainHandler::removeCallbacks)
        notifyProgress = object : Runnable {
            override fun run() {
                if (active !== this@DemucsAndroidForegroundService || !state.working) return
                val status = state.let { it.progress to it.message }
                if (status != previous) {
                    manager.notify(NOTIFICATION_ID, notification(status.first, status.second))
                    previous = status
                }
                mainHandler.postDelayed(this, 850)
            }
        }.also { mainHandler.postDelayed(it, 850) }
        resetInference()
        active = this
        state = state.copy(working = true, progress = 0, message = "Preparing file…")
        val thread = Thread {
            val wake = requireNotNull(getSystemService(PowerManager::class.java)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"StemStudio:split")
            val dir = File(filesDir,"session-" + UUID.randomUUID())
            val input = File(cacheDir, dir.name + ".audio")
            val pcm = File(cacheDir, dir.name + ".wav")
            var result = ""
            var saved = false
            try {
                wake.acquire(30 * 60 * 1000L)
                // No other worker can be running; clear inputs orphaned by a killed process.
                cacheDir.listFiles()?.forEach { file ->
                    if (file.isFile && file.name.matches(Regex("session-[a-fA-F0-9-]{36}\\.(audio|wav)"))) file.delete()
                }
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
                if (!cancelled && SplitHistory.reuse(this,hash)) {
                    result = "Already split · reused four saved tracks"
                    return@Thread
                }
                val memory = ActivityManager.MemoryInfo().also { requireNotNull(getSystemService(ActivityManager::class.java)).getMemoryInfo(it) }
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
                check(SplitHistory.save(this,dir.name,label,hash)) { "Couldn't save this session." }
                saved = true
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
                mainHandler.post {
                    if (active === this) {
                        state = SplitState(progress = if (saved) 100 else 0, message = result,
                            revision = state.revision + if (saved) 1 else 0)
                        worker = null
                        active = null
                        // A notification cancel action can advance startId before the job ends.
                        stopSelf()
                    }
                }
            }
        }
        worker = thread
        thread.start()
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        notifyProgress?.let(mainHandler::removeCallbacks)
        notifyProgress = null
        if (active === this) cancelJob()
        super.onDestroy()
    }
}
