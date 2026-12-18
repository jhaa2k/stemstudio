package com.github.sevagh.demucs_android

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.*
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class MainActivity : Activity() {
    private val remover get() = intent.getBooleanExtra("remover", false)
    private val bg = Color.rgb(16,22,24)
    private val card = Color.rgb(26,36,39)
    private val ink = Color.rgb(239,247,244)
    private val dim = Color.rgb(173,192,186)
    private val mint = Color.rgb(165,243,203)
    private val colors = listOf(mint,0xffefb6fa.toInt(),0xffa9c7ff.toInt(),0xffffd0a1.toInt())
    private val stems = DemucsAndroidForegroundService.stems
    private val gains = IntArray(4) { 100 }
    private val muted = BooleanArray(4)
    private var solo = -1
    private var vocalMix = false
    private var pickerUri: Uri? = null
    private var title = ""
    private lateinit var status: TextView
    private lateinit var source: TextView
    private lateinit var choose: Button
    private lateinit var start: Button
    private lateinit var cancel: Button
    private lateinit var progress: ProgressBar
    private lateinit var result: LinearLayout
    private var transport: Button? = null
    private var timeline: SeekBar? = null
    private var clock: TextView? = null
    private var mixer: Playback? = null
    private var dir: File? = null
    private var resultPath: String? = null
    private var scrubbing = false
    private var exporting = false
    private var exportType = 0
    private var exportDir: File? = null
    private var exportGains = FloatArray(4)
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setOnAudioFocusChangeListener { change -> if (change < 0) mixer?.pause() }.build()
    }
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val state = DemucsAndroidForegroundService.state
            val hint = if (state.message.isEmpty()) "" else state.message
            if (status.text.toString() != hint) status.text = hint
            status.visibility = if (hint.isEmpty()) View.GONE else View.VISIBLE
            progress.visibility = if (state.working) View.VISIBLE else View.GONE
            progress.progress = state.progress
            choose.isEnabled = !state.working && !exporting
            start.isEnabled = choose.isEnabled && pickerUri != null
            cancel.visibility = if (state.working) View.VISIBLE else View.GONE
            if (!state.working && !exporting) loadResult()
            val play = mixer
            if (play != null && !scrubbing) {
                timeline?.progress = play.position/441
                clock?.text = "${time(play.position)}  /  ${time(play.frames)}"
                transport?.text = if (play.playing) "Pause" else "Play mix"
            }
            handler.postDelayed(this,180)
        }
    }
    private fun launchPicker() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*")
            .addCategory(Intent.CATEGORY_OPENABLE), 1)
    }

    private fun launchSave(type: String, file: String) {
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).setType(type)
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,file), 2)
        }.onFailure { exporting=false; toast("No file picker available.") }
    }

    @Deprecated("Classic Android document picker callback")
    override fun onActivityResult(request: Int, code: Int, data: Intent?) {
        super.onActivityResult(request,code,data)
        val uri = if (code == RESULT_OK) data?.data else null
        if (request == 2) {
            if (uri != null) export(uri) else exporting=false
        } else if (request == 1 && uri != null) {
            pickerUri = uri
            title = runCatching {
                contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use {
                    if(it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull() ?: "Selected audio"
            source.text = title
            start.isEnabled = !DemucsAndroidForegroundService.state.working
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        val scroll = ScrollView(this).apply { setBackgroundColor(bg); isFillViewport = true }
        val body = column().apply { setPadding(dp(20),dp(24),dp(20),dp(26)) }
        scroll.addView(body); setContentView(scroll)
        body.addView(label("STEMSTUDIO   /   OFFLINE",12,mint,true))
        body.addView(label(if (remover) "Vocal Remover" else "4-track Splitter",32,ink,true),margin(10))
        body.addView(label(if (remover) "Separate vocals from a song and save an instrumental or vocal-only mix." else "Isolate the vocals, drums, bass and other instruments. Mix them at your own levels.",15,dim),margin(6))
        val input = panel()
        body.addView(input,margin(22))
        input.addView(label("01  /  AUDIO SOURCE",12,mint,true))
        source = label("Choose a song from your device",17,ink,true)
        input.addView(source,margin(10))
        input.addView(label("MP3, WAV, FLAC, OGG or Opus · Up to 5 minutes",13,dim),margin(5))
        choose = button("Browse files") { launchPicker() }
        input.addView(choose,margin(12))
        start = button(if (remover) "Separate vocals" else "Split into 4 tracks",true) {
            pickerUri?.let { uri ->
                mixer?.pause()
                runCatching { startForegroundService(Intent(this,DemucsAndroidForegroundService::class.java).setData(uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra("title",title)) }
                    .onFailure { toast("Couldn't start the split. Try again.") }
            }
        }
        start.isEnabled = false
        input.addView(start)
        progress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { max=100; visibility=View.GONE }
        input.addView(progress,margin(8))
        status = label("",14,dim)
        input.addView(status,margin(5))
        cancel = button("Cancel split") { DemucsAndroidForegroundService.cancel() }.apply { visibility = View.GONE }
        input.addView(cancel)
        result = column()
        body.addView(result,margin(16))
        body.addView(label("Audio never leaves this app for processing. Separation quality depends on the mix, and older phones may take longer.",13,dim),margin(16))
        pickerUri = savedInstanceState?.getString("picker")?.let(Uri::parse)
        title = savedInstanceState?.getString("source").orEmpty()
        if (pickerUri != null) source.text = title
        if (savedInstanceState?.getBoolean("exporting") == true) {
            exporting = true
            exportType = savedInstanceState.getInt("export-type")
            exportDir = savedInstanceState.getString("export-dir")?.let(::File)
            exportGains = savedInstanceState.getFloatArray("export-gains") ?: FloatArray(4) { 1f }
        }
        loadResult()
    }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("picker",pickerUri?.toString()); out.putString("source",title)
        out.putBoolean("exporting",exporting)
        out.putInt("export-type",exportType)
        out.putString("export-dir",exportDir?.path)
        out.putFloatArray("export-gains",exportGains)
        super.onSaveInstanceState(out)
    }
    override fun onStart() { super.onStart(); handler.post(tick) }
    override fun onStop() {
        handler.removeCallbacks(tick); mixer?.pause(); audio.abandonAudioFocusRequest(focus); super.onStop()
    }
    private fun loadResult() {
        val prefs = getSharedPreferences("studio",Context.MODE_PRIVATE)
        val key = prefs.getString("session",null) ?: return
        if (resultPath == key) return
        resultPath = key
        mixer?.pause()
        val folder = File(filesDir,key)
        val playback = runCatching { Playback(folder,stems) { runOnUiThread { toast("Couldn't play this mix.") } } }.getOrElse {
            result.removeAllViews()
            result.addView(label("Saved tracks are missing. Split the song again.",14,dim))
            return
        }
        dir = folder
        mixer = playback
        gains.fill(100); muted.fill(false); solo = -1
        if (remover) for (i in muted.indices) muted[i] = if (vocalMix) i != 0 else i == 0
        applyMix()
        result.removeAllViews()
        val panel = panel()
        result.addView(panel)
        panel.addView(label("02  /  STEM MIXER",12,mint,true))
        panel.addView(label(prefs.getString("title","Current mix") ?: "Current mix",20,ink,true),margin(8))
        if (remover) {
            panel.addView(button(if (vocalMix) "Play instrumental instead" else "Switch to vocals only") {
                vocalMix = !vocalMix; resultPath = null; loadResult()
            },margin(8))
            panel.addView(label(if (vocalMix) "Vocal-only mix" else "Instrumental mix",13,mint),margin(4))
        }

        val time = label("0:00  /  ${time(playback.frames)}",13,dim)
        clock = time
        panel.addView(time,margin(8))
        timeline = SeekBar(this).apply {
            max = ((playback.frames+440)/441).coerceAtLeast(1)
            contentDescription = "Playback position"
            listen({ if (scrubbing) time.text = "${time(it*441)}  /  ${time(playback.frames)}" else playback.move(it*441) },
                { scrubbing = true }, { playback.move(progress*441); scrubbing = false })
        }
        panel.addView(timeline)
        transport = button("Play mix",true) {
            if (playback.playing) { playback.pause(); audio.abandonAudioFocusRequest(focus) }
            else if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) playback.play()
            else toast("Audio is busy in another app.")
        }
        panel.addView(transport)
        val shortcuts = row()
        panel.addView(shortcuts,margin(8))
        val refresh = mutableListOf<() -> Unit>()
        shortcuts.addView(button("All tracks") { muted.fill(false); solo = -1; applyMix(); refresh.forEach { it() } },weight())
        shortcuts.addView(button("Karaoke") { muted.fill(false); muted[0]=true; solo=-1; applyMix(); refresh.forEach { it() } },weight())
        stems.forEachIndexed { i, name ->
            val track = panel(0xff243134.toInt())
            panel.addView(track,margin(10))
            val header = row()
            track.addView(header)
            val nameLabel = name.replaceFirstChar(Char::uppercase)
            header.addView(label(nameLabel,16,colors[i],true),weight())
            val value = label("100%",13,dim)
            header.addView(value)
            track.addView(SeekBar(this).apply {
                max=100; progress=100; contentDescription="$nameLabel volume"
                progressTintList=ColorStateList.valueOf(colors[i]); thumbTintList=ColorStateList.valueOf(colors[i])
                listen({ gains[i]=it; value.text="$it%"; applyMix() })
            })
            val switches = row()
            track.addView(switches)
            val silent = button("Mute") { muted[i]=!muted[i]; applyMix(); refresh.forEach { it() } }
            val alone = button("Solo") { solo=if(solo==i) -1 else i; applyMix(); refresh.forEach { it() } }
            switches.addView(silent,weight()); switches.addView(alone,weight())
            refresh += {
                silent.text=if(muted[i]) "Unmute" else "Mute"
                alone.text=if(solo==i) "Clear solo" else "Solo"
                silent.contentDescription="${silent.text} $nameLabel"
                alone.contentDescription="${alone.text} $nameLabel"
            }
            refresh.last()()
        }
        panel.addView(button("Export audio") {
            if (exporting || DemucsAndroidForegroundService.state.working) return@button
            val choices = arrayOf("Current mix · WAV","All four stems · ZIP","Vocals · WAV","Drums · WAV","Bass · WAV","Other · WAV")
            AlertDialog.Builder(this).setTitle("Save to device").setItems(choices) { _, n ->
                exportType=n; exportDir=folder; exportGains=currentGains(); exporting=true
                when(n) {
                    1 -> launchSave("application/zip","StemStudio-stems.zip")
                    0 -> launchSave("audio/wav","StemStudio-mix.wav")
                    else -> launchSave("audio/wav","${stems[n-2]}.wav")
                }
            }.show()
        },margin(12))
    }
    private fun currentGains() = FloatArray(4) {
        if ((solo >= 0 && solo != it) || (solo < 0 && muted[it])) 0f else gains[it]/100f
    }
    private fun applyMix() { mixer?.gains = currentGains() }
    private fun export(uri: Uri) {
        val folder = exportDir ?: run { exporting=false; return }
        val type = exportType
        val volumes = exportGains.copyOf()
        Thread {
            val ok = runCatching {
                requireNotNull(contentResolver.openOutputStream(uri,"w")).buffered().use { out ->
                    when(type) {
                        0 -> StemMixer(folder,stems).use { it.write(out,volumes) }
                        1 -> ZipOutputStream(out).use { zip ->
                            stems.forEach { stem ->
                                zip.putNextEntry(ZipEntry("$stem.wav"))
                                StemMixer(folder,listOf(stem)).use { it.write(zip,floatArrayOf(1f)) }
                                zip.closeEntry()
                            }
                        }
                        else -> StemMixer(folder,listOf(stems[type-2])).use { it.write(out,floatArrayOf(1f)) }
                    }
                }
            }.isSuccess
            runOnUiThread { exporting=false; toast(if(ok) "Audio saved" else "Couldn't save audio. Check storage and try again.") }
        }.start()
    }
    private fun SeekBar.listen(change: (Int)->Unit, begin: ()->Unit = {}, end: SeekBar.()->Unit = {}) {
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar,p: Int,user: Boolean) { if(user) change(p) }
            override fun onStartTrackingTouch(bar: SeekBar) { begin() }
            override fun onStopTrackingTouch(bar: SeekBar) { bar.end() }
        })
    }
    private fun dp(n: Int) = (n*resources.displayMetrics.density + .5f).toInt()
    private fun time(frame: Int): String {
        val seconds=frame/RATE
        return "%d:%02d".format(Locale.ROOT,seconds/60,seconds%60)
    }
    private fun toast(s: String) = Toast.makeText(this,s,Toast.LENGTH_SHORT).show()
    private fun column() = LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL }
    private fun panel(color: Int = card) = column().apply {
        background = rounded(color,18); setPadding(dp(14),dp(14),dp(14),dp(14))
    }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius=dp(radius).toFloat() }
    private fun margin(top: Int) = LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(top) }
    private fun weight() = LinearLayout.LayoutParams(0,-2,1f)
    private fun label(s: String,size: Int,color: Int,bold: Boolean=false) = TextView(this).apply {
        text=s; textSize=size.toFloat(); setTextColor(color)
        if(bold) typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
    }
    private fun button(s: String,main: Boolean=false,action: ()->Unit) = Button(this).apply {
        text=s; isAllCaps=false; minHeight=dp(48); minimumHeight=dp(48)
        setTextColor(if(main) bg else ink)
        backgroundTintList = ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),
            intArrayOf(0xff84928e.toInt(),if(main) mint else 0xff304246.toInt()))
        setOnClickListener { action() }
    }
}
