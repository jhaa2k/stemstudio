package com.jhaa2k.stemstudio.flutter

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import com.github.sevagh.demucs_android.BridgeMetadata
import com.github.sevagh.demucs_android.DemucsAndroidForegroundService
import com.github.sevagh.demucs_android.MainActivity as NativeStudio
import com.github.sevagh.demucs_android.NativeTools
import com.github.sevagh.demucs_android.Playback
import com.github.sevagh.demucs_android.RATE
import com.github.sevagh.demucs_android.SplitHistory
import com.github.sevagh.demucs_android.SplitState
import com.github.sevagh.demucs_android.StemExports
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

class MainActivity : FlutterActivity() {
    private val stems = listOf("vocals", "bass", "drums", "other")
    private val exportWorker = Executors.newSingleThreadExecutor()
    private val metadataWorker = Executors.newSingleThreadExecutor()
    private var channel: MethodChannel? = null
    private var picking: MethodChannel.Result? = null
    private var export: ExportFlow? = null
    private var session: String? = null
    private var directory: File? = null
    private var player: Playback? = null
    private var levels = FloatArray(4) { 1f }
    private var audioMeta = emptyMap<String, Any?>()
    private var metaStatus = "idle"
    private var bridgeMessage: String? = null
    private var pendingStart: SplitState? = null
    private var pendingSince = 0L
    private var pendingDemo = false
    private var pendingCancel = false
    @Volatile private var destroyed = false
    private var shared = mutableListOf<Map<String, String>>()
    private var launchAction: String? = null
    private val audio by lazy { requireNotNull(getSystemService(AudioManager::class.java)) { "Audio service is unavailable." } }
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { if (it < 0) player?.pause() }.build()
    }
    private val studioPrefs get() = getSharedPreferences("studio", MODE_PRIVATE)
    private val appearance get() = getSharedPreferences("flutter-settings", MODE_PRIVATE)

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        volumeControlStream = AudioManager.STREAM_MUSIC
        receiveShared(intent)
        channel = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "stemstudio/native").also { it.setMethodCallHandler(::dispatch) }
    }

    private fun dispatch(call: MethodCall, result: MethodChannel.Result) {
        try {
            when (call.method) {
                "pickAudio" -> pickAudio(result)
                "getSharedAudio" -> {
                    result.success(mapOf("uris" to shared.toList()))
                    shared.clear()
                }
                "getLaunchAction" -> {
                    result.success(launchAction)
                    launchAction = null
                }
                "startSplit" -> {
                    val raw = call.argument<String>("uri") ?: throw IllegalArgumentException("Choose an audio file.")
                    val uri = Uri.parse(raw)
                    require(uri.scheme == "content") { "Choose an audio file with the Android file picker." }
                    start(uri, call.argument<String>("title") ?: displayName(uri))
                    result.success(true)
                }
                "startDemo" -> demo(result)
                "getState" -> result.success(statePayload(call.argument<Boolean>("includeWaveforms") != false))
                "getWaveforms" -> {
                    loadSession()
                    result.success(audioMeta["waveforms"] ?: emptyMap<String, Any>())
                }
                "getCapabilities" -> result.success(mapOf(
                    "engineAvailable" to engineAvailable(),
                    "models" to listOf(mapOf("id" to "demucs", "label" to "Demucs", "available" to engineAvailable())),
                    "formats" to StemExports.formats(),
                    "sampleRate" to RATE,
                    "nativeTools" to true,
                    "onlineImport" to false,
                    "accountRequired" to false,
                    "maxInputBytes" to 80 * 1024 * 1024,
                    "maxDurationSeconds" to maxDuration()
                ))
                "pause" -> {
                    pause(); result.success(true)
                }
                "play" -> {
                    val p = requirePlayer()
                    check(audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { "Audio is in use by another app." }
                    bridgeMessage = null
                    p.play(); result.success(true)
                }
                "seek" -> {
                    val p = requirePlayer()
                    val frame = call.argument<Number>("frame")?.toLong() ?: 0L
                    p.move(frame.coerceIn(0L, p.frames.toLong()).toInt())
                    result.success(true)
                }
                "setMix" -> {
                    levels = gains(call.argument<Any>("gains"))
                    player?.gains = levels.copyOf()
                    result.success(true)
                }
                "save" -> save(call.arguments as? Map<*, *> ?: emptyMap<String, Any>(), result)
                "cancelSplit" -> {
                    pendingCancel = pendingDemo || pendingStart != null || splitState().working
                    if (splitState().working) runCatching { DemucsAndroidForegroundService.cancel() }
                    result.success(pendingCancel)
                }
                "openTool" -> {
                    val id = call.argument<Number>("tool")?.toInt() ?: -1
                    openLegacyTool(id)
                    result.success(true)
                }
                "getHistory" -> result.success(SplitHistory.list(this))
                "openSession" -> {
                    requireIdleLibrary()
                    val key = call.argument<String>("session") ?: return result.success(false)
                    val opened = SplitHistory.open(this, key)
                    if (opened) { bridgeMessage = null; loadSession() }
                    result.success(opened)
                }
                "removeSession" -> {
                    requireIdleLibrary()
                    val key = call.argument<String>("session") ?: return result.success(false)
                    val removed = SplitHistory.remove(this, key)
                    if (removed) loadSession()
                    result.success(removed)
                }
                "getPreferences" -> result.success(mapOf(
                    "theme" to (appearance.getString("theme","system") ?: "system"),
                    "language" to (appearance.getString("language","en") ?: "en"),
                    "reduceMotion" to appearance.getBoolean("reduceMotion", false)
                ))
                "setPreferences" -> {
                    appearance.edit().apply {
                        call.argument<String>("theme")?.takeIf { it in listOf("dark","light","system") }?.let { putString("theme", it) }
                        call.argument<String>("language")?.takeIf { it in listOf("en","hi") }?.let { putString("language", it) }
                        call.argument<Boolean>("reduceMotion")?.let { putBoolean("reduceMotion", it) }
                    }.apply()
                    result.success(true)
                }
                else -> result.notImplemented()
            }
        } catch (failure: Exception) {
            result.error("native_error", safeMessage(failure, "Couldn't complete this action."), null)
        } catch (_: LinkageError) {
            result.error("engine_unavailable", "This build does not include the engine for this Android device.", null)
        }
    }

    private fun pickAudio(result: MethodChannel.Result) {
        check(picking == null && export == null) { "Close the current file dialog first." }
        picking = result
        val choose = Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        try { startActivityForResult(choose, PICK) } catch (e: Exception) { picking = null; throw e }
    }

    private fun safeUri(raw: Uri?): Boolean = raw?.scheme == "content"

    private fun audioUris(data: Intent?, incoming: Boolean): List<Uri> {
        if (data == null) return emptyList()
        val uris = linkedSetOf<Uri>()
        data.clipData?.let { clip ->
            repeat(minOf(clip.itemCount, 64)) { i -> clip.getItemAt(i).uri?.let { if (safeUri(it)) uris.add(it) } }
        }
        data.data?.let { if (safeUri(it)) uris.add(it) }
        if (incoming) {
            when (data.action) {
                Intent.ACTION_SEND -> {
                    @Suppress("DEPRECATION")
                    data.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { if (safeUri(it)) uris.add(it) }
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    @Suppress("DEPRECATION")
                    data.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.take(64)?.forEach { if (safeUri(it)) uris.add(it) }
                }
            }
        }
        return uris.take(64)
    }

    private fun descriptions(uris: List<Uri>): List<Map<String, String>> = uris.map {
        mapOf("uri" to it.toString(), "title" to displayName(it))
    }

    private fun displayName(uri: Uri) = runCatching {
        contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.take(180) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Selected audio"

    private fun receiveShared(incoming: Intent?) {
        when (incoming?.action) {
            "com.jhaa2k.stemstudio.action.SPLIT" -> { launchAction = "split"; return }
            "com.jhaa2k.stemstudio.action.RECENT" -> { launchAction = "recent"; return }
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_VIEW -> Unit
            else -> return
        }
        runCatching {
            shared.addAll(descriptions(audioUris(incoming,true)))
            if (shared.size > 64) shared = shared.takeLast(64).toMutableList()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        receiveShared(intent)
        if (shared.isNotEmpty()) channel?.invokeMethod("sharedAudioAvailable", null)
        if (launchAction != null) channel?.invokeMethod("launchActionAvailable", null)
    }

    private fun engineAvailable(): Boolean = runCatching { DemucsAndroidForegroundService.state; true }.getOrDefault(false)

    private fun maxDuration(): Int {
        val manager = getSystemService(android.app.ActivityManager::class.java) ?: return 120
        val info = android.app.ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
        return if (info.totalMem < 3L * 1024 * 1024 * 1024) 120 else 300
    }

    private fun splitState(): SplitState = runCatching { DemucsAndroidForegroundService.state }
        .getOrElse { SplitState(message = "The offline engine isn't available on this device.") }

    private fun start(uri: Uri, title: String) {
        requireIdleLibrary()
        check(engineAvailable()) { "The offline engine isn't available on this device." }
        pause()
        bridgeMessage = null
        pendingCancel = false
        pendingStart = splitState()
        pendingSince = SystemClock.elapsedRealtime()
        try {
            startForegroundService(Intent(this, DemucsAndroidForegroundService::class.java).setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra("title",title.take(180)))
        } catch (e: Exception) { pendingStart = null; throw e }
        // Notification consent is nonblocking; Android still runs the foreground job
        // when denied. Do not request it before starting the service from this Activity.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            && !appearance.getBoolean("notificationPrompted",false)) {
            appearance.edit().putBoolean("notificationPrompted",true).apply()
            runCatching { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION) }
        }
    }

    private fun demo(result: MethodChannel.Result) {
        requireIdleLibrary()
        pendingDemo = true
        pendingCancel = false
        metadataWorker.execute {
            val input = runCatching { BridgeMetadata.demo(this) }
            onUi {
                pendingDemo = false
                if (pendingCancel) {
                    pendingCancel = false
                    result.error("cancelled","Demo cancelled.",null)
                } else input.onSuccess { uri ->
                    runCatching { start(uri,"StemStudio demo.wav") }.onSuccess { result.success(true) }
                        .onFailure { result.error("demo_failed",safeMessage(it,"Couldn't start the demo."),null) }
                }.onFailure { result.error("demo_failed",safeMessage(it,"Couldn't prepare the demo."),null) }
            }
        }
    }

    private fun statePayload(includeWaveforms: Boolean): Map<String, Any?> {
        val state = splitState()
        if (pendingStart != null) {
            if (state !== pendingStart || state.working) {
                pendingStart = null
                if (pendingCancel && state.working) runCatching { DemucsAndroidForegroundService.cancel() }
                pendingCancel = false
            } else if (SystemClock.elapsedRealtime() - pendingSince > 4000L) {
                pendingStart = null
                bridgeMessage = "Android didn't start processing. Return to the app and try again."
                pendingCancel = false
            }
        }
        val working = state.working || pendingStart != null || pendingDemo
        if (!working) loadSession()
        val status = when {
            working -> "processing"
            bridgeMessage != null -> "error"
            state.message == "Split cancelled" -> "cancelled"
            state.progress == 100 || state.message.startsWith("Already split") -> "done"
            state.message.isNotBlank() -> "error"
            session != null -> "done"
            else -> "idle"
        }
        val shown = when {
            pendingCancel -> "Cancelling…"
            pendingDemo -> "Preparing the demo…"
            pendingStart != null -> "Preparing audio…"
            bridgeMessage != null -> bridgeMessage
            else -> state.message
        }
        val p = player
        return mapOf(
            "working" to working, "progress" to (if (pendingDemo || pendingStart != null) 0 else state.progress),
            "message" to shown, "status" to status, "revision" to state.revision,
            "session" to session, "title" to (if (session != null) studioPrefs.getString("title", "Untitled") else null),
            "frames" to (p?.frames ?: 0), "position" to (p?.position ?: 0), "playing" to (p?.playing == true),
            "sampleRate" to RATE, "bpm" to audioMeta["bpm"], "key" to audioMeta["key"],
            "waveforms" to (if (includeWaveforms) audioMeta["waveforms"] else null),
            "metadataStatus" to metaStatus, "engineAvailable" to engineAvailable()
        )
    }

    private fun loadSession() {
        val key = studioPrefs.getString("session",null)?.takeIf { SESSION.matches(it) }
        if (session == key) return
        pause()
        audioMeta = emptyMap()
        metaStatus = "idle"
        val root = key?.let { File(filesDir,it) }?.takeIf { it.isDirectory }
        directory = root
        session = key
        player = if (root != null) runCatching {
            Playback(root,stems) { onUi { if (session == key) bridgeMessage = "Couldn't play the saved audio." } }
                .apply { gains = levels.copyOf() }
        }.getOrElse { bridgeMessage = "These stems are missing or damaged. Split the file again."; null } else null
        if (player != null && root != null) {
            metaStatus = "loading"
            metadataWorker.execute {
                val m = runCatching { BridgeMetadata.read(root,stems) }
                onUi {
                    if (session == key) {
                        audioMeta = m.getOrDefault(emptyMap())
                        metaStatus = if (m.isSuccess) "ready" else "unavailable"
                    }
                }
            }
        }
    }

    private fun requirePlayer(): Playback {
        check(!splitState().working && pendingStart == null && !pendingDemo) { "Wait for separation to finish." }
        loadSession()
        return player ?: throw IllegalStateException("Split a song first.")
    }

    private fun requireIdleLibrary() {
        check(!splitState().working && pendingStart == null && !pendingDemo && export == null) { "Wait for the current operation to finish." }
    }

    private fun pause() {
        player?.pause()
        runCatching { audio.abandonAudioFocusRequest(focus) }
    }

    private fun openLegacyTool(id: Int) {
        require(id in 0..8) { "This tool isn't available." }
        if (id == 8) { tapTempo(); return }
        val launch = if (id <= 1) Intent(this,NativeStudio::class.java).putExtra("remover",id == 0)
            else Intent(this,NativeTools::class.java).putExtra("tool",id)
        startActivity(launch)
    }

    private fun tapTempo() {
        val scale = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = (20 * scale).toInt()
            setPadding(pad,pad,pad,pad)
        }
        val display = TextView(this).apply {
            text = "— BPM"; textSize = 24f; gravity = Gravity.CENTER
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val hints = TextView(this).apply { text = "Tap at least four beats."; gravity = Gravity.CENTER }
        var last = 0L
        val intervals = ArrayDeque<Long>()
        box.addView(display)
        box.addView(hints)
        box.addView(Button(this).apply {
            isAllCaps = false
            text = "Tap the beat"
            minHeight = (48 * scale).toInt()
            setOnClickListener {
                val now = SystemClock.elapsedRealtime()
                val since = now - last
                if (last == 0L || since > 2000) {
                    intervals.clear()
                    display.text = "— BPM"
                } else if (since < 200) return@setOnClickListener
                else {
                    if (intervals.size == 8) intervals.removeFirst()
                    intervals.addLast(since)
                    if (intervals.size >= 3) {
                        val sorted = intervals.sorted()
                        val period = (sorted[(sorted.size-1)/2] + sorted[sorted.size/2]) / 2.0
                        display.text = String.format(Locale.getDefault(),"%.1f BPM",60000.0 / period)
                    }
                }
                last = now
                hints.text = "${intervals.size + 1} recent beats"
            }
        })
        AlertDialog.Builder(this).setTitle("Tap tempo").setView(box)
            .setNeutralButton("Reset",null).setNegativeButton("Close",null).create().also { dialog ->
                dialog.setOnShowListener {
                    dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
                        last = 0; intervals.clear(); display.text = "— BPM"; hints.text = "Tap at least four beats."
                    }
                }
                dialog.show()
            }
    }

    private fun gains(arg: Any?): FloatArray {
        val provided = when (arg) {
            is List<*> -> { require(arg.size == 4) { "Expected four stem levels." }; arg }
            is Map<*, *> -> stems.map { arg[it] ?: 1.0 }
            null -> return levels.copyOf()
            else -> throw IllegalArgumentException("Invalid stem levels.")
        }
        return FloatArray(4) { i ->
            val level = (provided[i] as? Number)?.toDouble() ?: throw IllegalArgumentException("Invalid stem level.")
            require(level.isFinite() && level in 0.0..2.0) { "Stem level must be between 0 and 200%." }
            level.toFloat()
        }
    }

    private data class ExportFlow(val result: MethodChannel.Result, var file: File? = null)

    private fun save(args: Map<*, *>, result: MethodChannel.Result) {
        check(export == null && picking == null) { "Another file operation is running." }
        requirePlayer()
        val source = directory ?: throw IOException("The saved stems are missing.")
        val mode = (args["kind"] ?: args["mode"] ?: "mix").toString()
        require(mode in listOf("mix","zip","stem","daw","midi")) { "Unknown export type." }
        val prefs = linkedMapOf<Any?,Any?>().apply {
            putAll(args)
            put("mode",mode)
            put("gains",stems.zip(gains(args["gains"]).map { it.toDouble() }).toMap())
        }
        val title = studioPrefs.getString("title","StemStudio") ?: "StemStudio"
        val flow = ExportFlow(result)
        export = flow
        exportWorker.execute {
            var file: File? = null
            try {
                val generated = StemExports.build(applicationContext,source,title,prefs) { percent ->
                    onUi { if (export === flow) channel?.invokeMethod("exportProgress",percent) }
                }
                file = generated
                val destination = args["destination"]?.toString()
                if (destination == "downloads") {
                    val output = StemExports.publish(applicationContext, generated)
                    if (output != null) {
                        generated.delete()
                        onUi { finishExport(flow,mapOf("saved" to true,"uri" to output.toString())) }
                    } else onUi { offerSave(flow,generated) }
                } else if (destination == "share") {
                    val chooser = StemExports.share(applicationContext, generated)
                    onUi {
                        runCatching { startActivity(chooser) }
                            .onSuccess { finishExport(flow,mapOf("shared" to true)) }
                            .onFailure { generated.delete(); failExport(flow,it) }
                    }
                } else onUi { offerSave(flow,generated) }
                if (destroyed) generated.delete()
            } catch (e: Exception) {
                file?.delete()
                onUi { failExport(flow,e) }
            } catch (_: OutOfMemoryError) {
                file?.delete()
                onUi { failExport(flow,IOException("Not enough memory to export these edits. Export a shorter range or turn off pitch and tempo edits.")) }
            }
        }
    }

    private fun offerSave(flow: ExportFlow, file: File) {
        if (export !== flow) { file.delete(); return }
        flow.file = file
        val mime = StemExports.mime(file.name)
        val destination = Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE,file.name).putExtra(Intent.EXTRA_LOCAL_ONLY,true)
        runCatching { startActivityForResult(destination,SAVE) }.onFailure { file.delete(); failExport(flow,it) }
    }

    private fun finishExport(flow: ExportFlow, payload: Map<String, Any?>) {
        if (export === flow) { export = null; flow.result.success(payload) }
    }

    private fun failExport(flow: ExportFlow, error: Throwable) {
        if (export === flow) { export = null; flow.result.error("export_failed",safeMessage(error,"Couldn't export the selected audio."),null) }
    }

    @Deprecated("Android SAF uses the legacy Activity callback on this Flutter embedding.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        when (requestCode) {
            PICK -> {
                val r = picking ?: return
                picking = null
                val uris = if (resultCode == Activity.RESULT_OK) audioUris(data,false) else emptyList()
                for (uri in uris) runCatching {
                    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                r.success(mapOf("uris" to descriptions(uris)))
            }
            SAVE -> {
                val flow = export ?: return
                val file = flow.file ?: return
                val chosen = data?.data
                if (resultCode != Activity.RESULT_OK || chosen == null) {
                    file.delete()
                    finishExport(flow,mapOf("saved" to false,"cancelled" to true))
                    return
                }
                exportWorker.execute {
                    try {
                        val stream = contentResolver.openOutputStream(chosen,"wt") ?: throw IOException("Couldn't open the destination.")
                        stream.buffered().use { out -> file.inputStream().buffered().use { it.copyTo(out,64 * 1024) } }
                        onUi { finishExport(flow,mapOf("saved" to true,"uri" to chosen.toString(),"name" to file.name)) }
                    } catch (e: Exception) {
                        onUi { failExport(flow,e) }
                    } finally { file.delete() }
                }
            }
        }
    }

    override fun onStop() { pause(); super.onStop() }

    @Volatile private var finished = false
    override fun onDestroy() {
        destroyed = true
        finished = true
        channel?.setMethodCallHandler(null)
        channel = null
        pause()
        picking?.error("closed","File selection was interrupted.",null)
        picking = null
        export?.file?.delete()
        export?.result?.error("closed","Export was interrupted.",null)
        export = null
        exportWorker.shutdownNow()
        metadataWorker.shutdownNow()
        super.onDestroy()
    }

    private fun onUi(action: () -> Unit) { runOnUiThread { if (!finished) action() } }

    private fun safeMessage(error: Throwable, fallback: String): String =
        error.message?.takeIf { it.isNotBlank() && !it.contains(filesDir.path) && !it.contains(cacheDir.path) }?.take(300) ?: fallback

    companion object {
        private const val PICK = 9601
        private const val SAVE = 9602
        private const val NOTIFICATION = 9603
        private val SESSION = Regex("session-[0-9a-fA-F-]{36}")
    }
}
