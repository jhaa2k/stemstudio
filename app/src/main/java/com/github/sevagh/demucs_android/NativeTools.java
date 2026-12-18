package com.github.sevagh.demucs_android;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.*;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public final class NativeTools extends Activity {
    private static final int BG=0xff10141d,CARD=0xff1d2332,INK=0xfff6f7fe,DIM=0xffb5bfd4,ACCENT=0xffcebeff;
    private static final int PICK=10,SAVE=11,MIC=12;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final ArrayList<Uri> files=new ArrayList<>();
    private final ArrayList<View> inputs=new ArrayList<>();
    private LinearLayout page, source;
    private TextView message, lengthText, recTime;
    private Button record,stop,preview,save,apply,playOriginal;
    private SeekBar transport;
    private EditText x,y,z;
    private CheckBox fade;
    private MediaPlayer player,backing;
    private android.media.AudioFocusRequest audioFocus;
    private boolean scrubbing,playingOriginal;
    private volatile boolean recording=false,alive=true;
    private boolean busy;
    private long recStart;
    private File result,voice,root,playingFile;
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private int tool;
    private static final String[] HEAD={"Pitch & Speed","Key & BPM","Audio Cutter","Audio Joiner","Voice Recorder","Karaoke"};
    private static final String[] INFO={"Transpose and change tempo independently. Preview before exporting.","Estimate the key and tempo from the first 30 seconds.","Choose a precise start and end. Add optional fades.","Reorder up to 10 tracks. Mixed sample rates are adjusted locally.","Record from your microphone, preview the take, then save it.","Play a backing track, record your voice and export a mix. Use headphones to avoid echo."};

    @Override public void onCreate(Bundle state){
        super.onCreate(state);
        tool=Math.max(2,Math.min(7,getIntent().getIntExtra("tool",2)));
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        root=new File(getCacheDir(),"tool-"+UUID.randomUUID());root.mkdirs();
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(BG);
        page=column();page.setPadding(dp(18),dp(20),dp(18),dp(24));scroll.addView(page);
        page.addView(button("‹  All tools",false,this::finish),space(0));
        page.addView(label("STEMSTUDIO  /  ON DEVICE",12,ACCENT,true),space(18));
        page.addView(label(HEAD[tool-2],30,INK,true),space(4));
        page.addView(label(INFO[tool-2],15,DIM,false),space(6));
        LinearLayout form=panel();
        page.addView(form,space(22));
        if(tool!=6){
            form.addView(label("SOURCE",12,ACCENT,true));
            Button b=button(tool==5?"Add audio files":tool==7?"Choose backing track":"Choose audio",false,this::pick);
            inputs.add(b);form.addView(b,space(8));
            source=column();form.addView(source,space(6));refreshFiles();
            if(tool!=5){
                playOriginal=button("Preview source",false,()->preview(true));form.addView(playOriginal,space(6));inputs.add(playOriginal);
                lengthText=label("",13,DIM,false);form.addView(lengthText,space(4));
            }
        }
        if(tool==2){x=number(form,"Pitch  ·  semitones","0",true);y=number(form,"Speed  ·  multiplier","1.00",false);}
        if(tool==4){x=number(form,"Start  ·  seconds","0",false);y=number(form,"End  ·  seconds (blank = end)","",false);
            fade=new CheckBox(this);fade.setText("Add short fades");fade.setTextColor(INK);fade.setMinHeight(dp(48));form.addView(fade,space(4));inputs.add(fade);}
        if(tool==6||tool==7) {
            recTime=label("0:00",30,INK,true);form.addView(recTime,space(10));
            record=button("Start recording",true,this::requestMic);stop=button("Stop recording",false,this::stopTake);
            form.addView(record,space(8));form.addView(stop,space(5));
            page.addView(label("Microphone is used only while recording in this screen.",13,DIM,false),space(6));
        }
        if(tool==7){x=number(form,"Backing volume  ·  %","85",false);y=number(form,"Voice volume  ·  %","100",false);z=number(form,"Voice timing offset  ·  ms","0",true);}
        if(tool!=6){apply=button(tool==3?"Analyze audio":tool==7?"Build karaoke mix":tool==4?"Trim audio":tool==5?"Join tracks":"Apply pitch & speed",true,this::process);form.addView(apply,space(14));}
        LinearLayout output=panel();page.addView(output,space(13));
        output.addView(label("RESULT",12,ACCENT,true));
        message=label("Nothing processed yet.",15,INK,false);message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);output.addView(message,space(6));
        if(tool==7){Button take=button("Preview voice take",false,()->{if(voice!=null)play(voice,false);else note("Record your voice first.");});output.addView(take,space(6));}
        preview=button("Play result",false,()->preview(false));output.addView(preview,space(8));
        transport=new SeekBar(this);transport.setContentDescription("Preview playback position");output.addView(transport,space(4));
        transport.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean byUser){if(byUser&&player!=null)try{player.seekTo(p);}catch(IllegalStateException ignored){}}
            public void onStartTrackingTouch(SeekBar b){scrubbing=true;}
            public void onStopTrackingTouch(SeekBar b){scrubbing=false;}
        });
        save=button("Save WAV",false,this::savePicker);output.addView(save,space(8));
        if(tool==3){save.setVisibility(View.GONE);preview.setVisibility(View.GONE);transport.setVisibility(View.GONE);}
        setContentView(scroll);refresh();handler.post(refreshClock);
    }
    private final Runnable refreshClock=new Runnable(){public void run(){
        if(!alive)return;
        if(recording&&recTime!=null)recTime.setText(time((android.os.SystemClock.elapsedRealtime()-recStart)/1000));
        if(player!=null&&!scrubbing)try{transport.setProgress(player.getCurrentPosition());}catch(IllegalStateException ignored){}
        handler.postDelayed(this,180);
    }};
    private String time(long s){return String.format(Locale.ROOT,"%d:%02d",s/60,s%60);}
    private void refresh(){
        for(View b:inputs)b.setEnabled(!busy&&!recording);
        if(apply!=null)apply.setEnabled(!busy&&!recording&&!files.isEmpty()&&(tool!=7||voice!=null)&&(tool!=5||files.size()>=2));
        if(playOriginal!=null)playOriginal.setEnabled(!busy&&!recording&&!files.isEmpty());
        if(record!=null)record.setEnabled(!busy&&!recording&&(tool!=7||!files.isEmpty()));
        if(stop!=null)stop.setEnabled(recording);
        preview.setEnabled(result!=null&&!busy&&!recording);
        save.setEnabled(result!=null&&!busy&&!recording);
        transport.setEnabled(!recording&&player!=null);
    }
    private void refreshFiles(){
        if(source==null)return;
        source.removeAllViews();
        for(int i=0;i<files.size();i++){
            final int k=i;
            LinearLayout line=column();
            line.addView(label((tool==5?(i+1)+". ":"")+name(files.get(i)),14,INK,true));
            if(tool==5){
                LinearLayout controls=new LinearLayout(this);
                Button up=button("↑",false,()->move(k,-1));up.setContentDescription("Move track "+(i+1)+" up");up.setEnabled(i>0);
                Button down=button("↓",false,()->move(k,1));down.setContentDescription("Move track "+(i+1)+" down");down.setEnabled(i<files.size()-1);
                Button remove=button("×",false,()->{if(!busy){files.remove(k);clearResult();refreshFiles();refresh();}});remove.setContentDescription("Remove track "+(i+1));
                for(Button b:new Button[]{up,down,remove}) controls.addView(b,new LinearLayout.LayoutParams(0,-2,1));
                line.addView(controls);
            }
            source.addView(line,space(5));
        }
        if(files.isEmpty())source.addView(label("No file selected",14,DIM,false));
    }
    private void move(int i,int by){if(busy||i+by<0||i+by>=files.size())return;Collections.swap(files,i,i+by);clearResult();refreshFiles();}
    private void pick(){
        Intent in=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("audio/*").addCategory(Intent.CATEGORY_OPENABLE);
        in.putExtra(Intent.EXTRA_LOCAL_ONLY,true);
        if(tool==5)in.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        try{startActivityForResult(in,PICK);}catch(Exception e){note("No local file picker available.");}
    }
    private void savePicker(){
        if(result==null)return;
        String[] names={"Pitch-and-Speed","Analysis","Trimmed","Joined","Recording","Karaoke-Mix"};
        try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("audio/wav").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY,true).putExtra(Intent.EXTRA_TITLE,"StemStudio-"+names[tool-2]+".wav"),SAVE);}
        catch(Exception e){note("No local save destination available.");}
    }
    @Override protected void onActivityResult(int req,int code,Intent data){
        super.onActivityResult(req,code,data);
        if(code!=RESULT_OK||data==null)return;
        if(req==PICK){
            ArrayList<Uri> picked=new ArrayList<>();ClipData clip=data.getClipData();
            if(clip!=null)for(int j=0;j<clip.getItemCount();j++){Uri u=clip.getItemAt(j).getUri();if(u!=null)picked.add(u);}
            else if(data.getData()!=null)picked.add(data.getData());
            if(picked.isEmpty())return;
            if(tool==5){for(Uri u:picked)if(files.size()<10)files.add(u);}else {files.clear();files.add(picked.get(0));if(tool==7&&voice!=null){voice.delete();voice=null;}}
            stopPlayback();clearResult();refreshFiles();refresh();
            if(tool==5){note(files.size()+" tracks selected · Up to 10");}
            else probe(files.get(0));
        }
        if(req==SAVE&&data.getData()!=null&&result!=null){
            Uri uri=data.getData(); File stable=result;
            job("Saving WAV…",()->{
                try(InputStream in=new FileInputStream(stable);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                    if(out==null)throw new IOException("Couldn't open the destination.");LocalAudio.copy(in,out,LocalAudio.MAX_BYTES+44L);
                }
                post(()->note("WAV saved."));
            });
        }
    }
    @SuppressWarnings("resource") // release() works on API 26, unlike AutoCloseable.close().
    private void probe(Uri uri){
        if(lengthText!=null)lengthText.setText("");
        worker.execute(()->{
            MediaMetadataRetriever r=new MediaMetadataRetriever();
            try{
                r.setDataSource(this,uri);
                long ms=Long.parseLong(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
                post(()->{if(!files.isEmpty()&&files.get(0).equals(uri)&&lengthText!=null)
                    lengthText.setText(String.format(Locale.ROOT,"%s  ·  %.2f seconds",time(ms/1000),ms/1000d));});
            }catch(Exception ignored){}finally{try{r.release();}catch(Exception ignored){}}
        });
    }
    private String name(Uri uri){
        try(android.database.Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c!=null&&c.moveToFirst()&&!c.isNull(0))return c.getString(0);
        }catch(Exception ignored){}
        return "Selected audio";
    }
    private interface Operation { void run()throws Exception; }
    private void job(String pending,Operation action){
        if(busy||recording)return;
        busy=true;note(pending);refresh();
        worker.execute(()->{
            try{action.run();}
            catch(Exception e){post(()->note(e.getMessage()==null?"Couldn't process this audio.":e.getMessage()));}
            catch(OutOfMemoryError e){post(()->note("Not enough memory for this clip. Try a shorter file."));}
            finally{post(()->{busy=false;refresh();});}
        });
    }
    private void preview(boolean original){
        if(recording||busy)return;
        if(player!=null&&playingOriginal==original&&(original||result!=null&&result.equals(playingFile))){try{
            if(player.isPlaying()){player.pause();if(original&&playOriginal!=null)playOriginal.setText("Resume source");else preview.setText("Resume result");return;}
            if(requestFocus()){player.start();if(original&&playOriginal!=null)playOriginal.setText("Pause source");else preview.setText("Pause result");}return;
        }catch(Exception ignored){stopPlayback();}}
        if(!original){if(result!=null)play(result,false);return;}
        if(!files.isEmpty()){
            Uri uri=files.get(0);
            playUri(uri);
        }
    }
    private boolean requestFocus(){
        AudioManager am=getSystemService(AudioManager.class);
        if(audioFocus==null)audioFocus=new android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setOnAudioFocusChangeListener(c->{if(c<0&&player!=null)try{player.pause();}catch(Exception ignored){}}).build();
        return am.requestAudioFocus(audioFocus)==AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }
    private void playUri(Uri uri){playHandle(uri,null,true);}
    private void play(File f,boolean original){if(!busy&&!recording)playHandle(null,f,original);}
    private void playHandle(Uri uri,File f,boolean original){
        stopPlayback();
        try {
            MediaPlayer m=new MediaPlayer();player=m;playingOriginal=original;playingFile=f;
            m.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
            if(uri!=null)m.setDataSource(this,uri);else m.setDataSource(f.getAbsolutePath());
            m.setOnPreparedListener(p->{if(player!=p||!alive)return;transport.setMax(p.getDuration());refresh();if(requestFocus()){p.start();if(original&&playOriginal!=null)playOriginal.setText("Pause source");else if(f!=null&&f.equals(result)) preview.setText("Pause result");}});
            m.setOnCompletionListener(p->stopPlayback());
            m.setOnErrorListener((p,a,b)->{stopPlayback();note("Couldn't preview this audio.");return true;});
            m.prepareAsync();
        } catch(Exception e){stopPlayback();note("Couldn't preview this audio.");}
    }
    private void stopPlayback(){
        if(player!=null){player.release();player=null;}playingFile=null;
        if(audioFocus!=null)getSystemService(AudioManager.class).abandonAudioFocusRequest(audioFocus);
        if(preview!=null){preview.setText("Play result");transport.setProgress(0);transport.setEnabled(false);}
        if(playOriginal!=null)playOriginal.setText("Preview source");
    }
    private void clearResult(){
        if(result!=null&&result!=voice)result.delete();
        result=null;
    }
    private double value(EditText e,double def,double min,double max){
        if(e==null)return def;String s=e.getText().toString().trim();
        double v=def;try{if(!s.isEmpty())v=Double.parseDouble(s.replace(',','.'));}catch(NumberFormatException ex){v=Double.NaN;}
        if(!Double.isFinite(v)||v<min||v>max){e.setError("Use "+min+" to "+max);e.requestFocus();throw new IllegalArgumentException("Check the highlighted value.");}
        return v;
    }
    private void process(){
        if(files.isEmpty()||busy||recording)return;
        final double a,b,c;
        try{
            a=tool==2?value(x,0,-12,12):tool==4?value(x,0,0,3600):tool==7?value(x,85,0,200):0;
            b=tool==2?value(y,1,.5,2):tool==4?value(y,3601,0,3601):tool==7?value(y,100,0,200):0;
            c=tool==7?value(z,0,-1000,1000):0;
        }catch(IllegalArgumentException e){note(e.getMessage());return;}
        final boolean fades=fade!=null&&fade.isChecked();
        final List<Uri> selection=new ArrayList<>(files);
        final File take=voice;
        stopPlayback();
        job(tool==3?"Analyzing key and tempo…":"Processing on this device…",()->{
            ArrayList<File> inputs=new ArrayList<>();
            ArrayList<WavEdit> opened=new ArrayList<>();
            File out=null;
            try{
                for(Uri u:selection){
                    LocalAudio.check();File f=File.createTempFile("decoded-",".wav",root);inputs.add(f);LocalAudio.decode(this,u,f);opened.add(new WavEdit(f));
                }
                WavEdit w=opened.get(0);
                if(tool==3){
                    StudioDsp.Analysis stats=StudioDsp.analyze(LocalAudio.read(w,w.rate*30L),w.channels,w.rate);
                    post(()->note((stats.bpm==0?"Tempo unclear":stats.bpm+" BPM")+"  ·  "+stats.key+"\nEstimated from the first 30 seconds."));
                    return;
                }
                out=File.createTempFile("result-",".wav",root);
                if(tool==4){
                    long first=Math.round(a*w.rate),limit=b==3601?w.frames:Math.round(b*w.rate);
                    if(first>=limit||limit>w.frames)throw new IOException("End must follow start and stay inside the track.");
                    try(DataOutputStream os=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))){
                        WavEdit.header(os,limit-first,w);w.copy(os,first,limit-first,fades);
                    }
                }else if(tool==5)LocalAudio.join(opened.toArray(new WavEdit[0]),out);
                else if(tool==2){
                    if(w.frames*w.channels>16_000_000)throw new IOException("Trim this track before changing pitch or speed.");
                    short[] v=StudioDsp.pitchSpeed(LocalAudio.read(w,w.frames),w.channels,w.rate,a,b);LocalAudio.write(out,v,w.rate,w.channels);
                }else if(tool==7){
                    if(take==null)throw new IOException("Record your voice first.");
                    if(w.frames*w.channels>16_000_000)throw new IOException("Trim the backing track before making a mix.");
                    try(WavEdit m=new WavEdit(take)){
                        short[] speech=LocalAudio.read(m,m.frames);
                        speech=StudioDsp.resample(speech,m.channels,(int)Math.max(1,Math.round(m.frames*(double)w.rate/m.rate)));
                        short[] mix=StudioDsp.mix(LocalAudio.read(w,w.frames),speech,w.channels,m.channels,(int)Math.round(c*w.rate/1000),a/100,b/100);
                        LocalAudio.write(out,mix,w.rate,w.channels);
                    }
                }
                final File ready=out;out=null;
                post(()->{clearResult();result=ready;note("Ready to preview or save.");});
            }finally{for(WavEdit f:opened)try{f.close();}catch(IOException ignored){}for(File f:inputs)f.delete();if(out!=null)out.delete();}
        });
    }
    private void requestMic(){
        if(busy||recording)return;
        if(checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC);return;
        }
        startTake();
    }
    @Override public void onRequestPermissionsResult(int req,String[] p,int[] g){
        super.onRequestPermissionsResult(req,p,g);
        if(req==MIC){if(g.length>0&&g[0]==PackageManager.PERMISSION_GRANTED)startTake();else note("Microphone denied. Enable it in Android Settings to record.");}
    }
    private void startTake(){
        if(busy||recording)return;
        if(tool==7&&files.isEmpty()){note("Choose a backing track first.");return;}
        stopPlayback();busy=true;note("Starting microphone…");refresh();
        final Uri track=tool==7?files.get(0):null;
        if(track!=null){
            try {
                backing=new MediaPlayer();backing.setDataSource(this,track);
                backing.setOnPreparedListener(p->{if(!alive||backing!=p)return;if(!requestFocus()){releaseBacking();busy=false;refresh();note("Audio is in use by another app.");return;}capture();});
                backing.setOnErrorListener((p,a,b)->{releaseBacking();busy=false;refresh();note("Couldn't play the backing track.");return true;});
                backing.prepareAsync();
            }catch(Exception e){releaseBacking();busy=false;refresh();note("Couldn't play the backing track.");}
        }else capture();
    }
    private void capture(){
        recording=true;recStart=android.os.SystemClock.elapsedRealtime();note("Recording…");refresh();
        worker.execute(()->{
            File temp=null;AudioRecord mic=null;
            try {
                int hz=LocalAudio.RECORD_RATE, min=AudioRecord.getMinBufferSize(hz,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
                if(min<=0)throw new IOException("Microphone format is unavailable.");
                mic=new AudioRecord(MediaRecorder.AudioSource.MIC,hz,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(min*2,8192));
                if(mic.getState()!=AudioRecord.STATE_INITIALIZED)throw new IOException("Couldn't initialize the microphone.");
                temp=File.createTempFile("take-",".wav",root);
                try(RandomAccessFile out=new RandomAccessFile(temp,"rw")){
                    out.seek(44);short[] frame=new short[2048];byte[] bytes=new byte[4096];
                    mic.startRecording();if(mic.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IOException("Microphone is unavailable.");
                    post(()->{if(recording&&backing!=null)try{backing.start();}catch(Exception e){stopTake();note("Couldn't start the backing track.");}});
                    long total=0;
                    while(recording&&total<hz*2L*180){
                        int n=mic.read(frame,0,frame.length);
                        if(n<0)throw new IOException("Recording stopped unexpectedly.");
                        for(int i=0;i<n;i++){bytes[2*i]=(byte)frame[i];bytes[2*i+1]=(byte)(frame[i]>>8);}
                        out.write(bytes,0,n*2);total+=n*2;
                    }
                    if(total<1024)throw new IOException("Recording is too short.");
                    out.seek(0);LocalAudio.wavHeader(out,total,hz,1);
                }
                final File done=temp;temp=null;
                post(()->{clearResult();if(voice!=null)voice.delete();voice=done;if(tool==6)result=done;note(tool==6?"Recording ready to preview or save.":"Voice take ready. Build a mix or preview the take.");});
            }catch(Exception e){post(()->note(e.getMessage()==null?"Couldn't record audio.":e.getMessage()));}
            finally{if(mic!=null){try{mic.stop();}catch(Exception ignored){}mic.release();}if(temp!=null)temp.delete();
                recording=false;post(()->{releaseBacking();busy=false;refresh();});}
        });
    }
    private void stopTake(){recording=false;releaseBacking();refresh();}
    private void releaseBacking(){if(backing!=null){backing.release();backing=null;if(audioFocus!=null)getSystemService(AudioManager.class).abandonAudioFocusRequest(audioFocus);}}
    private void note(String s){if(message!=null)message.setText(s);}
    private void post(Runnable r){runOnUiThread(()->{if(alive)r.run();});}
    @Override protected void onStop(){stopPlayback();if(recording)stopTake();else if(backing!=null){releaseBacking();busy=false;refresh();}super.onStop();}
    @Override protected void onDestroy(){
        alive=false;recording=false;handler.removeCallbacksAndMessages(null);stopPlayback();releaseBacking();
        worker.execute(()->{File[] f=root.listFiles();if(f!=null)for(File a:f)a.delete();root.delete();});worker.shutdown();
        super.onDestroy();
    }
    private LinearLayout column(){LinearLayout w=new LinearLayout(this);w.setOrientation(LinearLayout.VERTICAL);return w;}
    private LinearLayout panel(){LinearLayout w=column();w.setPadding(dp(16),dp(15),dp(16),dp(16));w.setBackground(shape(CARD,20));return w;}
    private GradientDrawable shape(int fill,int radius){GradientDrawable d=new GradientDrawable();d.setColor(fill);d.setCornerRadius(dp(radius));return d;}
    private TextView label(String s,int size,int color,boolean bold){TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;}
    private Button button(String s,boolean primary,Runnable r){Button b=new Button(this);b.setAllCaps(false);b.setText(s);b.setTextColor(primary?BG:INK);b.setMinHeight(dp(48));b.setMinimumHeight(dp(48));
        b.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x36ffffff),shape(primary?ACCENT:0xff333b50,13),null));b.setOnClickListener(v->r.run());return b;}
    private EditText number(LinearLayout p,String name,String initial,boolean signed){TextView label=label(name,13,DIM,true);p.addView(label,space(9));EditText e=new EditText(this);e.setId(View.generateViewId());label.setLabelFor(e.getId());e.setText(initial);e.setTextColor(INK);e.setHintTextColor(DIM);
        e.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL|(signed?InputType.TYPE_NUMBER_FLAG_SIGNED:0));e.setSingleLine(true);e.setMinHeight(dp(48));p.addView(e,space(0));inputs.add(e);return e;}
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout.LayoutParams space(int top){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(top);return p;}
}
