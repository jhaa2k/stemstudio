package com.github.sevagh.demucs_android

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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
    private val waveforms = mutableListOf<StemWaveform>()
    private var shownFrame = -1
    private var pickerUri: Uri? = null
    private var title = ""
    private lateinit var status: TextView
    private lateinit var source: TextView
    private lateinit var choose: Button
    private lateinit var demo: Button
    private lateinit var start: Button
    private lateinit var cancel: Button
    private lateinit var progress: ProgressBar
    private lateinit var result: LinearLayout
    private var transport: Button? = null
    private var timeline: SeekBar? = null
    private var clock: TextView? = null
    private var mixer: Playback? = null
    private var resultPath: String? = null
    private var scrubbing = false
    private var exporting = false
    private var exportType = 0
    private var exportDir: File? = null
    private var exportGains = FloatArray(4)
    private val audio by lazy { requireNotNull(getSystemService(AudioManager::class.java)) }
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
            demo.isEnabled = choose.isEnabled
            start.isEnabled = choose.isEnabled && pickerUri != null
            cancel.visibility = if (state.working) View.VISIBLE else View.GONE
            start.visibility = if (pickerUri != null && !state.working) View.VISIBLE else View.GONE
            if (!state.working && !exporting) loadResult()
            val play = mixer
            if (play != null && !scrubbing) {
                timeline?.progress = play.position/441
                showPosition(play.position, play.frames)
                val buttonTitle = if (play.playing) "Pause" else if (remover) "Play" else "Play mix"
                transport?.let { if (it.text.toString() != buttonTitle) it.text = buttonTitle }
                transport?.isEnabled = !state.working
            }
            handler.postDelayed(this,180)
        }
    }
    private fun launchPicker() {
        runCatching {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY,true), 1)
        }.onFailure { toast("No local file picker available.") }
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
            beginSplit()
        }
    }

    private fun beginSplit() {
        if (DemucsAndroidForegroundService.state.working || exporting) return
        val uri = pickerUri ?: return
        mixer?.pause()
        runCatching { startForegroundService(Intent(this,DemucsAndroidForegroundService::class.java).setData(uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra("title",title)) }
            .onFailure { toast("Couldn't start the split. Try again.") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        val scroll = ScrollView(this).apply { setBackgroundColor(bg); isFillViewport = true }
        val body = column().apply { setPadding(dp(20),dp(24),dp(20),dp(26)) }
        scroll.addView(body); setContentView(scroll)
        body.addView(button("‹  All tools") { finish() })
        body.addView(label("STEMSTUDIO   /   OFFLINE",12,mint,true),margin(12))
        body.addView(label(if (remover) "Vocal Remover" else "4-track Splitter",32,ink,true),margin(10))
        body.addView(label(if (remover) "Separate vocals from a song and save an instrumental or vocal-only mix." else "Isolate the vocals, drums, bass and other instruments. Mix them at your own levels.",15,dim),margin(6))
        val input = panel()
        body.addView(input,margin(16))
        input.addView(label("01  /  AUDIO SOURCE",12,mint,true))
        source = label("Choose a song from your device",17,ink,true)
        input.addView(source,margin(10))
        input.addView(label("MP3, WAV, AAC/M4A, FLAC, OGG or Opus",13,dim),margin(5))
        choose = button("Browse my files",true) { launchPicker() }
        input.addView(choose,margin(12))
        demo = button("Try a demo clip") {
            runCatching { StudioDemo.file(this) }.onSuccess {
                title = "StemStudio demo.wav"
                pickerUri = Uri.fromFile(it)
                source.text = title
                beginSplit()
            }.onFailure { toast("Couldn't prepare the demo clip.") }
        }
        input.addView(demo)
        start = button(if (remover) "Separate again" else "Split again") { beginSplit() }
        start.isEnabled = false
        start.visibility = View.GONE
        input.addView(start)
        progress = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply { max=100; visibility=View.GONE }
        input.addView(progress,margin(8))
        status = label("",14,dim)
        input.addView(status,margin(5))
        cancel = button("Cancel split") { DemucsAndroidForegroundService.cancel() }.apply { visibility = View.GONE }
        input.addView(cancel)
        result = column()
        body.addView(result,margin(16))
        body.addView(label("Files stay on this device. Separation can take longer on older phones.",13,dim),margin(12))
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
        mixer = null
        timeline = null
        clock = null
        transport = null
        waveforms.clear()
        shownFrame = -1
        val folder = File(filesDir,key)
        val playback = runCatching { Playback(folder,stems) { runOnUiThread { toast("Couldn't play this mix.") } } }.getOrElse {
            result.removeAllViews()
            result.addView(label("Saved tracks are missing. Split the song again.",14,dim))
            return
        }
        mixer = playback
        gains.fill(100); muted.fill(false); solo = -1
        if (remover) selectRemoverMode(false)
        result.removeAllViews()
        val panel = panel()
        result.addView(panel)
        panel.addView(label(if (remover) "02  /  COMPARE TRACKS" else "02  /  STEM MIXER",12,mint,true))
        panel.addView(label(prefs.getString("title","Last split").orEmpty().ifBlank { "Last split" },18,ink,true),margin(6))
        val building = mutableListOf<Pair<StemWaveform,FloatArray>>()
        val refresh = mutableListOf<() -> Unit>()
        if (remover) {
            val modes = row()
            panel.addView(modes,margin(8))
            val instrumental = button("Instrumental") { selectRemoverMode(false); refresh.forEach { it() } }
            val vocals = button("Vocals") { selectRemoverMode(true); refresh.forEach { it() } }
            modes.addView(instrumental,weight()); modes.addView(vocals,weight())
            refresh += {
                selectButton(instrumental,!vocalMix,"Instrumental"); selectButton(vocals,vocalMix,"Vocals only")
                waveforms.getOrNull(0)?.alpha = if(vocalMix) .45f else 1f
                waveforms.getOrNull(1)?.alpha = if(vocalMix) 1f else .45f
            }
            listOf("Instrumental" to floatArrayOf(0f,1f,1f,1f),"Vocals" to floatArrayOf(1f,0f,0f,0f)).forEachIndexed { i,(name,levels) ->
                panel.addView(label(name,13,if(i==0) mint else colors[1],true),margin(6))
                val wave = StemWaveform(if(i==0) mint else colors[1])
                waveforms.add(wave)
                building.add(wave to levels)
                panel.addView(wave,LinearLayout.LayoutParams(-1,dp(28)))
            }
            refresh.last()()
        }

        clock = label("0:00  /  ${time(playback.frames)}",13,dim)
        panel.addView(clock,margin(6))
        timeline = SeekBar(this).apply {
            max = ((playback.frames+440)/441).coerceAtLeast(1)
            minHeight=dp(48)
            contentDescription = "Playback position"
            listen({ val frame = (it*441).coerceAtMost(playback.frames)
                if (!scrubbing) playback.move(frame)
                showPosition(frame, playback.frames)
            }, { scrubbing = true }, { playback.move(progress*441); scrubbing = false })
        }
        panel.addView(timeline)
        transport = button(if (remover) "Play" else "Play mix",true) {
            if (DemucsAndroidForegroundService.state.working) return@button
            if (playback.playing) { playback.pause(); audio.abandonAudioFocusRequest(focus) }
            else if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) playback.play()
            else toast("Audio is busy in another app.")
        }
        panel.addView(transport)
        if (!remover) {
            val shortcuts = row()
            panel.addView(shortcuts,margin(6))
            shortcuts.addView(button("All tracks") { muted.fill(false); solo = -1; applyMix(); refresh.forEach { it() } },weight())
            shortcuts.addView(button("Karaoke") { muted.fill(false); muted[0]=true; solo=-1; applyMix(); refresh.forEach { it() } },weight())
        }
        if (!remover) stems.forEachIndexed { i, name ->
            val track = column().apply {
                setPadding(dp(10),dp(6),dp(10),dp(6))
                background = rounded(0xff243134.toInt(),13)
            }
            panel.addView(track,margin(8))
            val header = row()
            track.addView(header)
            val nameLabel = name.replaceFirstChar(Char::uppercase)
            header.addView(label(nameLabel,16,colors[i],true),weight())
            val silent = button("Mute") { muted[i]=!muted[i]; applyMix(); refresh.forEach { it() } }
            val alone = button("Solo") { solo=if(solo==i) -1 else i; applyMix(); refresh.forEach { it() } }
            header.addView(silent); header.addView(alone)
            val wave = StemWaveform(colors[i])
            waveforms.add(wave)
            building.add(wave to FloatArray(stems.size) { if (it == i) 1f else 0f })
            track.addView(wave,LinearLayout.LayoutParams(-1,dp(20)))
            val level = row()
            track.addView(level)
            val value = label("100%",13,dim)
            level.addView(SeekBar(this).apply {
                max=100; progress=100; minHeight=dp(48); contentDescription="$nameLabel volume"
                progressTintList=ColorStateList.valueOf(colors[i]); thumbTintList=ColorStateList.valueOf(colors[i])
                listen({ gains[i]=it; value.text="$it%"; applyMix() })
            },weight())
            level.addView(value,LinearLayout.LayoutParams(dp(44),-2))
            refresh += {
                selectButton(silent,muted[i],"${if (muted[i]) "Unmute" else "Mute"} $nameLabel")
                selectButton(alone,solo==i,"${if (solo==i) "Clear solo" else "Solo"} $nameLabel")
                wave.alpha=if (if(solo>=0) solo!=i else muted[i]) .45f else 1f
            }
            refresh.last()()
        }
        panel.addView(button("Save audio") {
            if (exporting || DemucsAndroidForegroundService.state.working) return@button
            val choices = if (remover) arrayOf("Instrumental · WAV","Vocals · WAV")
                else arrayOf("Current mix · WAV","All four stems · ZIP","Vocals · WAV","Drums · WAV","Bass · WAV","Other · WAV")
            AlertDialog.Builder(this).setTitle("Save to device").setItems(choices) { _, n ->
                exportDir=folder; exporting=true
                if (remover) {
                    exportType=if(n==0) 0 else 2
                    exportGains=floatArrayOf(0f,1f,1f,1f)
                    launchSave("audio/wav",if(n==0) "StemStudio-instrumental.wav" else "StemStudio-vocals.wav")
                } else {
                    exportType=n; exportGains=currentGains()
                    when(n) {
                        1 -> launchSave("application/zip","StemStudio-stems.zip")
                        0 -> launchSave("audio/wav","StemStudio-mix.wav")
                        else -> launchSave("audio/wav","${stems[n-2]}.wav")
                    }
                }
            }.show()
        },margin(8))
        Thread {
            runCatching {
                StemMixer(folder, stems).use { stemMixer ->
                    building.forEach { (wave, levels) ->
                        val peaks = sampleWaveform(stemMixer, levels)
                        runOnUiThread {
                            if (!isDestroyed && mixer === playback) {
                                wave.peaks=peaks
                                wave.invalidate()
                            }
                        }
                    }
                }
            }
        }.start()
    }

    private fun selectRemoverMode(vocals: Boolean) {
        vocalMix = vocals
        for (i in muted.indices) muted[i] = if(vocals) i != 0 else i == 0
        applyMix()
    }

    private fun selectButton(button: Button, active: Boolean, description: String) {
        button.isSelected = active
        button.contentDescription=description
        button.backgroundTintList=ColorStateList.valueOf(if(active) mint else 0xff304246.toInt())
        button.setTextColor(if(active) bg else ink)
    }

    private fun showPosition(frame: Int, frames: Int) {
        if (shownFrame == frame) return
        shownFrame=frame
        val message="${time(frame)}  /  ${time(frames)}"
        clock?.let { if (it.text.toString() != message) it.text=message }
        for (wave in waveforms) {
            wave.played=frame.toFloat()/frames
            wave.invalidate()
        }
    }

    private fun sampleWaveform(mixer: StemMixer, levels: FloatArray): FloatArray {
        val peaks=FloatArray(104)
        val samples=FloatArray(BLOCK*2)
        for (i in peaks.indices) {
            // Take up to three short PCM windows per bar instead of reading the entire song.
            val first=(mixer.frames.toLong()*i/peaks.size).toInt()
            val end=(mixer.frames.toLong()*(i+1)/peaks.size).toInt().coerceAtLeast(first+1).coerceAtMost(mixer.frames)
            for (j in 0..2) {
                val start=first+(end-first)*j/3
                val count=minOf(BLOCK,end-start)
                if (count <= 0) continue
                mixer.render(start,count,levels,samples)
                for (k in 0 until count*2) peaks[i]=maxOf(peaks[i],kotlin.math.abs(samples[k]))
            }
        }
        return peaks
    }

    private inner class StemWaveform(private val tint: Int) : View(this@MainActivity) {
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        var peaks=FloatArray(0)
        var played=0f
        init { importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val mid=height/2f
            paint.strokeWidth=resources.displayMetrics.density
            paint.color=0xff476068.toInt()
            canvas.drawLine(0f,mid,width.toFloat(),mid,paint)
            if (peaks.isEmpty()) return
            val dx=width.toFloat()/peaks.size
            paint.strokeWidth=maxOf(1f,dx*.6f)
            paint.strokeCap=Paint.Cap.ROUND
            for (i in peaks.indices) {
                val x=(i+.5f)*dx
                val h=mid*.84f*kotlin.math.sqrt(peaks[i].coerceIn(0f,1f))
                paint.color=if (x < width*played) mint else tint
                paint.alpha=if(x < width*played) 255 else 148
                canvas.drawLine(x,mid-h,x,mid+h,paint)
            }
        }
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
