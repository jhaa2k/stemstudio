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
    private android.widget.Switch removeRange;
    private CheckBox fadeIn,fadeOut,stereoMic;
    private ToolWaveform waveform;
    private SeekBar startRange,endRange,pitch,speed,low,mid,high,reverb,vocalPitch;
    private TextView musical;
    private boolean fieldsChanging;
    private boolean draggingStart;
    private float durationSeconds;
    private int sourceBpm;
    private String sourceKey;
    private File decodedSource;
    private File pendingSave;
    private boolean exportAac;
    private MediaPlayer player,backing;
    private android.media.AudioFocusRequest audioFocus;
    private boolean scrubbing,playingOriginal;
    private volatile boolean recording=false,alive=true;
    private boolean busy;
    private long recStart;
    private File result,voice,root,playingFile;
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private int tool;
    private static final String[] HEAD={"Pitch Changer","Key & BPM Finder","Audio Cutter","Audio Joiner","Voice Recorder","Karaoke"};
    private static final String[] INFO={"Transpose and change tempo independently. Preview before exporting.","Analyze the key and tempo of up to 10 tracks, offline.","Keep or remove a range on the waveform. Add optional fades.","Reorder up to 10 tracks. Mixed sample rates are adjusted locally.","Record from your microphone, preview the take, then save it.","Play a backing track, record your voice and export a mix. Use headphones to avoid echo."};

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
            Button b=button(tool==5||tool==3?"Add audio files":tool==7?"Choose backing track":"Choose audio",false,this::pick);
            inputs.add(b);form.addView(b,space(8));
            source=column();form.addView(source,space(6));refreshFiles();
            if(tool!=5&&tool!=3){
                playOriginal=button("Preview source",false,()->preview(true));form.addView(playOriginal,space(6));inputs.add(playOriginal);
                lengthText=label("",13,DIM,false);form.addView(lengthText,space(4));
            }
        }
        if(tool==2){
            musical=label("Choose a track to analyze its key and tempo.",14,DIM,false);form.addView(musical,space(8));
            pitch=slider(form,"Pitch",24,12,v->String.format(Locale.ROOT,"%+d semitones",v-12),this::refreshMusic);
            speed=slider(form,"Speed",150,50,v->String.format(Locale.ROOT,"%.2f×",(v+50)/100d),this::refreshMusic);
        }
        if(tool==4){
            waveform=new ToolWaveform(this);waveform.setContentDescription("Audio waveform and selection. Use Start and End sliders to set the range.");
            LinearLayout.LayoutParams w=space(10);w.height=dp(84);form.addView(waveform,w);inputs.add(waveform);
            startRange=slider(form,"Range start",1000,0,v->secondsAt(v),()->editRange(true));
            endRange=slider(form,"Range end",1000,1000,v->secondsAt(v),()->editRange(false));
            waveform.gesture((position,down,up)->{
                if(down)draggingStart=Math.abs(position-startRange.getProgress()/1000f)<=Math.abs(position-endRange.getProgress()/1000f);
                int t=Math.round(position*1000);
                if(draggingStart)startRange.setProgress(Math.min(t,endRange.getProgress()-1));
                else endRange.setProgress(Math.max(t,startRange.getProgress()+1));
            });
            x=number(form,"Start · seconds","0",false);y=number(form,"End · seconds (blank = end)","",false);
            watchRange(x);watchRange(y);
            removeRange=new android.widget.Switch(this);removeRange.setText("Remove selection instead of keeping it");removeRange.setTextColor(INK);
            removeRange.setMinHeight(dp(48));form.addView(removeRange,space(6));inputs.add(removeRange);
            fadeIn=checkBox(form,"Fade in");fadeOut=checkBox(form,"Fade out");
        }
        if(tool==6||tool==7) {
            recTime=label("0:00",30,INK,true);form.addView(recTime,space(10));
            stereoMic=checkBox(form,"Prefer stereo microphone when supported");
            record=button("Start recording",true,this::requestMic);stop=button("Stop recording",false,this::stopTake);
            form.addView(record,space(8));form.addView(stop,space(5));
            page.addView(label("Microphone is used only while recording in this screen.",13,DIM,false),space(6));
        }
        if(tool==7){x=number(form,"Backing volume  ·  %","85",false);y=number(form,"Voice volume  ·  %","100",false);z=number(form,"Voice timing offset  ·  ms","0",true);}
        if(tool==6||tool==7){
            LinearLayout fx=panel();page.addView(fx,space(14));
            fx.addView(label("VOICE EDITOR",12,ACCENT,true));
            if(tool==6){
                x=number(fx,"Start · seconds","0",false);y=number(fx,"End · seconds (blank = end)","",false);
                fadeIn=checkBox(fx,"Fade in");fadeOut=checkBox(fx,"Fade out");
            }else vocalPitch=slider(fx,"Voice pitch",24,12,v->String.format(Locale.ROOT,"%+d semitones",v-12),()->{});
            low=slider(fx,"Bass",24,12,v->String.format(Locale.ROOT,"%+d dB",v-12),()->{});
            mid=slider(fx,"Mid",24,12,v->String.format(Locale.ROOT,"%+d dB",v-12),()->{});
            high=slider(fx,"Treble",24,12,v->String.format(Locale.ROOT,"%+d dB",v-12),()->{});
            reverb=slider(fx,"Reverb",100,0,v->v+"%",()->{});
        }
        apply=button(tool==3?"Analyze selected tracks":tool==6?"Apply voice edits":tool==7?"Build karaoke mix":tool==4?"Apply edit":tool==5?"Join tracks":"Apply pitch & speed",true,this::process);
        (tool>=6?page:form).addView(apply,space(14));
        LinearLayout output=panel();page.addView(output,space(13));
        output.addView(label("RESULT",12,ACCENT,true));
        message=label("Nothing processed yet.",15,INK,false);message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);output.addView(message,space(6));
        if(tool==6||tool==7){Button take=button("Preview voice take",false,()->{if(voice!=null)play(voice,false);else note("Record your voice first.");});output.addView(take,space(6));}
        preview=button("Play result",false,()->preview(false));output.addView(preview,space(8));
        transport=new SeekBar(this);transport.setContentDescription("Preview playback position");output.addView(transport,space(4));
        transport.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar b,int p,boolean byUser){if(byUser&&player!=null)try{player.seekTo(p);}catch(IllegalStateException ignored){}}
            public void onStartTrackingTouch(SeekBar b){scrubbing=true;}
            public void onStopTrackingTouch(SeekBar b){scrubbing=false;}
        });
        save=button("Save audio",false,this::savePicker);output.addView(save,space(8));
        if(tool==3){save.setVisibility(View.GONE);preview.setVisibility(View.GONE);transport.setVisibility(View.GONE);}
        setContentView(scroll);refresh();handler.post(refreshClock);
    }
    private final Runnable refreshClock=new Runnable(){public void run(){
        if(!alive)return;
        if(recording&&recTime!=null)recTime.setText(time((android.os.SystemClock.elapsedRealtime()-recStart)/1000));
        if(player!=null&&!scrubbing)try{int pos=player.getCurrentPosition();transport.setProgress(pos);
            if(waveform!=null&&playingOriginal&&player.getDuration()>0)waveform.cursor(pos/(float)player.getDuration());
        }catch(IllegalStateException ignored){}
        handler.postDelayed(this,180);
    }};
    private String time(long s){return String.format(Locale.ROOT,"%d:%02d",s/60,s%60);}
    private void refresh(){
        for(View b:inputs)b.setEnabled(!busy&&!recording);
        if(apply!=null)apply.setEnabled(!busy&&!recording&&(tool==6?voice!=null:!files.isEmpty())&&(tool!=7||voice!=null)&&(tool!=5||files.size()>=2));
        if(startRange!=null){startRange.setEnabled(!busy&&durationSeconds>0);endRange.setEnabled(!busy&&durationSeconds>0);waveform.setEnabled(!busy&&durationSeconds>0);}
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
            line.addView(label((tool==3||tool==5?(i+1)+". ":"")+name(files.get(i)),14,INK,true));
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
        if(tool==5||tool==3)in.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        try{startActivityForResult(in,PICK);}catch(Exception e){note("No local file picker available.");}
    }
    private void savePicker(){
        if(result==null||busy)return;
        new android.app.AlertDialog.Builder(this).setTitle("Export format")
            .setItems(new String[]{"WAV · lossless PCM","M4A · 96 kbps","M4A · 160 kbps","M4A · 256 kbps"},(dialog,which)->{
                File stable=result;if(stable==null)return;
                if(which==0){pickExport(stable,false);return;}
                int bitrate=which==1?96000:which==2?160000:256000;
                job("Encoding M4A…",()->{
                    File encoded=File.createTempFile("export-",".m4a",root);
                    try(WavEdit w=new WavEdit(stable)){ AudioExport.aac(w,encoded,bitrate); }
                    catch(Exception|OutOfMemoryError e){encoded.delete();throw e;}
                    post(()->{note("Choose a folder for the M4A.");pickExport(encoded,true);});
                });
            }).show();
    }
    private void pickExport(File file,boolean aac){
        String[] names={"Pitch-and-Speed","Analysis","Edited","Joined","Recording","Karaoke-Mix"};
        pendingSave=file;exportAac=aac;
        try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(aac?"audio/mp4":"audio/wav").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_LOCAL_ONLY,true).putExtra(Intent.EXTRA_TITLE,"StemStudio-"+names[tool-2]+(aac?".m4a":".wav")),SAVE);}
        catch(Exception e){cancelExport();note("No local save destination available.");}
    }
    private void cancelExport(){
        if(exportAac&&pendingSave!=null)pendingSave.delete();
        pendingSave=null;
    }
    @Override protected void onActivityResult(int req,int code,Intent data){
        super.onActivityResult(req,code,data);
        if(code!=RESULT_OK||data==null){if(req==SAVE)cancelExport();return;}
        if(req==PICK){
            ArrayList<Uri> picked=new ArrayList<>();ClipData clip=data.getClipData();
            if(clip!=null)for(int j=0;j<clip.getItemCount();j++){Uri u=clip.getItemAt(j).getUri();if(u!=null)picked.add(u);}
            else if(data.getData()!=null)picked.add(data.getData());
            if(picked.isEmpty())return;
            if(tool==5||tool==3){
                if(tool==3)files.clear();
                for(Uri u:picked)if(files.size()<10)files.add(u);
            }else{
                files.clear();files.add(picked.get(0));
                if(tool==7&&voice!=null){voice.delete();voice=null;}
            }
            stopPlayback();clearResult();clearPrepared();refreshFiles();refresh();
            if(tool==5||tool==3){note(files.size()+" selected · Up to 10"+(picked.size()>10?" (first 10 kept)":""));}
            else if(tool==2||tool==4)prepareSource(files.get(0));
        }
        if(req==SAVE&&data.getData()!=null&&pendingSave!=null){
            Uri uri=data.getData();File stable=pendingSave;boolean aac=exportAac;pendingSave=null;
            job("Saving audio…",()->{
                try{
                    try(InputStream in=new FileInputStream(stable);OutputStream out=getContentResolver().openOutputStream(uri,"wt")){
                        if(out==null)throw new IOException("Couldn't open the destination.");
                        LocalAudio.copy(in,out,Math.max(stable.length()+44L,LocalAudio.MAX_BYTES+44L));
                    }
                    post(()->note(aac?"M4A saved.":"WAV saved."));
                }finally{if(aac)stable.delete();}
            });
        }else if(req==SAVE)cancelExport();
    }
    private void clearPrepared(){
        if(decodedSource!=null)decodedSource.delete();
        decodedSource=null;durationSeconds=0;sourceBpm=0;sourceKey=null;refreshMusic();
        if(lengthText!=null)lengthText.setText("");
        if(waveform!=null){waveform.update(null); fieldsChanging=true;startRange.setProgress(0);endRange.setProgress(1000);x.setText("0");y.setText("");fieldsChanging=false;}
    }
    private void prepareSource(Uri uri){
        job("Reading the audio…",()->{
            File f=File.createTempFile("source-",".wav",root);
            try{
                LocalAudio.decode(this,uri,f);
                try(WavEdit w=new WavEdit(f)){
                    final float seconds=w.frames/(float)w.rate;
                    final float[] peaks=tool==4?ToolWaveform.read(w):null;
                    final StudioDsp.Analysis stats=tool==2&&w.frames>=2L*w.rate?StudioDsp.analyze(LocalAudio.read(w,30L*w.rate),w.channels,w.rate):null;
                    post(()->{
                        durationSeconds=seconds;decodedSource=f;
                        if(tool==2){sourceBpm=stats==null?0:stats.bpm;sourceKey=stats==null?"Undetermined":stats.key;refreshMusic();}
                        if(lengthText!=null)lengthText.setText(time((long)seconds)+"  ·  "+String.format(Locale.ROOT,"%.2f seconds",seconds));
                        if(waveform!=null){waveform.update(peaks);waveform.range(0,1);updateRangeLabels();}
                        note("Ready to edit.");
                    });
                }
            }catch(Exception|OutOfMemoryError e){f.delete();throw e;}
        });
    }
    private void refreshMusic(){
        if(musical==null)return;
        if(sourceKey==null){musical.setText("Choose a track to analyze its key and tempo.");return;}
        int shift=pitch==null?0:pitch.getProgress()-12; double ratio=speed==null?1:(speed.getProgress()+50)/100d;
        String dst=transpose(sourceKey,shift);
        String from=sourceBpm==0?"tempo unclear":sourceBpm+" BPM";
        String to=sourceBpm==0?"":(" · "+Math.round(sourceBpm*ratio)+" BPM");
        musical.setText(sourceKey+" · "+from+"   →   "+dst+to);
    }
    private static String transpose(String key,int shift){
        String[] notes={"C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B"};
        String[] flats={"C","D♭","D","E♭","E","F","G♭","G","A♭","A","B♭","B"};
        int space=key.indexOf(' ');if(space<0)return key;
        String note=key.substring(0,space).replace('#','♯').replace('b','♭');
        for(int i=0;i<12;i++)if(note.equals(notes[i])||note.equals(flats[i]))return notes[Math.floorMod(i+shift,12)]+key.substring(space);
        return key;
    }
    private String secondsAt(int v){return String.format(Locale.ROOT,"%.3f s",durationSeconds*v/1000);}
    private void updateRangeLabels(){
        if(startRange==null)return;
        ((TextView)startRange.getTag()).setText("Range start   "+secondsAt(startRange.getProgress()));
        ((TextView)endRange.getTag()).setText("Range end   "+secondsAt(endRange.getProgress()));
    }
    private void editRange(boolean start){
        if(fieldsChanging||startRange==null||endRange==null||durationSeconds<=0)return;
        fieldsChanging=true;
        if(startRange.getProgress()>=endRange.getProgress()){
            if(start)startRange.setProgress(endRange.getProgress()-1);
            else endRange.setProgress(startRange.getProgress()+1);
        }
        float a=startRange.getProgress()/1000f,b=endRange.getProgress()/1000f;
        x.setText(String.format(Locale.ROOT,"%.3f",a*durationSeconds));
        y.setText(b>=1?"":String.format(Locale.ROOT,"%.3f",b*durationSeconds));
        waveform.range(a,b);updateRangeLabels();fieldsChanging=false;
    }
    private void watchRange(EditText edit){
        edit.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){}
            public void afterTextChanged(android.text.Editable ignored){
                if(fieldsChanging||durationSeconds<=0)return;
                try{
                    float a=x.length()==0?0:Float.parseFloat(x.getText().toString().replace(',','.'));
                    float b=y.length()==0?durationSeconds:Float.parseFloat(y.getText().toString().replace(',','.'));
                    if(!Float.isFinite(a)||!Float.isFinite(b)||a<0||b>durationSeconds+.0005||a>=b)return;
                    fieldsChanging=true;startRange.setProgress(Math.round(a*1000/durationSeconds));endRange.setProgress(Math.round(b*1000/durationSeconds));
                    waveform.range(a/durationSeconds,Math.min(1,b/durationSeconds));updateRangeLabels();
                }catch(NumberFormatException ignore){}finally{fieldsChanging=false;}
            }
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
            if(decodedSource!=null)playHandle(null,decodedSource,true);else playUri(uri);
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
        if(waveform!=null)waveform.cursor(-1);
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
    private void analyzeTracks(List<Uri> selection){
        final List<String> names=new ArrayList<>(); for(Uri u:selection)names.add(name(u));
        job("Analyzing key and tempo…",()->{
            StringBuilder report=new StringBuilder();
            for(int j=0;j<selection.size();j++){
                LocalAudio.check();
                final int i=j;File f=File.createTempFile("analysis-",".wav",root);
                post(()->note("Analyzing "+(i+1)+" of "+selection.size()+"…"));
                if(j>0)report.append("\n\n");
                report.append(names.get(j)).append('\n');
                try{
                    LocalAudio.decode(this,selection.get(j),f,30);
                    try(WavEdit w=new WavEdit(f)){
                        StudioDsp.Analysis stats=StudioDsp.analyze(LocalAudio.read(w,w.rate*30L),w.channels,w.rate);
                        report.append(stats.key).append("  ·  ").append(stats.bpm==0?"Tempo unclear":stats.bpm+" BPM");
                    }
                }catch(IOException|IllegalArgumentException e){report.append(e.getMessage()==null?"Couldn't read this file.":e.getMessage());}
                finally{f.delete();}
            }
            String all=report+"\n\nEstimates use the first 30 seconds.";
            post(()->note(all));
        });
    }
    private static long endFrame(double limit,WavEdit w)throws IOException{
        if(limit==3601)return w.frames;
        long n=Math.round(limit*w.rate);
        if(n>w.frames && n-w.frames<=Math.ceil(.0005*w.rate))return w.frames;
        return n;
    }
    private void process(){
        if((tool==6?voice==null:files.isEmpty())||busy||recording)return;
        if(tool==3){analyzeTracks(new ArrayList<>(files));return;}
        final double a,b,c;
        try{
            a=tool==2?pitch.getProgress()-12:tool==4||tool==6?value(x,0,0,3600):tool==7?value(x,85,0,200):0;
            b=tool==2?(speed.getProgress()+50)/100d:tool==4||tool==6?value(y,3601,0,3601):tool==7?value(y,100,0,200):0;
            c=tool==7?value(z,0,-1000,1000):0;
        }catch(IllegalArgumentException e){note(e.getMessage());return;}
        final int bass=low==null?0:low.getProgress()-12,middle=mid==null?0:mid.getProgress()-12,treble=high==null?0:high.getProgress()-12;
        final int echo=reverb==null?0:reverb.getProgress(), vocalShift=vocalPitch==null?0:vocalPitch.getProgress()-12;
        final boolean remove=removeRange!=null&&removeRange.isChecked(), in=fadeIn!=null&&fadeIn.isChecked(), end=fadeOut!=null&&fadeOut.isChecked();
        final List<Uri> selection=new ArrayList<>(files);
        final File take=voice, prepared=decodedSource;
        stopPlayback();
        job("Processing on this device…",()->{
            ArrayList<File> temporary=new ArrayList<>();
            ArrayList<WavEdit> opened=new ArrayList<>();
            File out=File.createTempFile("result-",".wav",root);
            try{
                if(tool==6){
                    File cut=File.createTempFile("trimmed-take-",".wav",root);temporary.add(cut);
                    try(WavEdit w=new WavEdit(take)){ToolEdits.cut(w,cut,Math.round(a*w.rate),endFrame(b,w),false,in,end);}
                    try(WavEdit w=new WavEdit(cut)){
                        if(bass==0&&middle==0&&treble==0&&echo==0){
                            File unneeded=out;out=cut;temporary.remove(cut);unneeded.delete();
                        }else LocalAudio.write(out,ToolEdits.voiceEffects(LocalAudio.read(w,w.frames),w.channels,w.rate,bass,middle,treble,echo),w.rate,w.channels);
                    }
                }else{
                    if(prepared!=null&&tool!=5)opened.add(new WavEdit(prepared));
                    else for(Uri u:selection){
                        LocalAudio.check();File f=File.createTempFile("decoded-",".wav",root);temporary.add(f);LocalAudio.decode(this,u,f);opened.add(new WavEdit(f));
                    }
                    WavEdit w=opened.get(0);
                    if(tool==4)ToolEdits.cut(w,out,Math.round(a*w.rate),endFrame(b,w),remove,in,end);
                    else if(tool==5)LocalAudio.join(opened.toArray(new WavEdit[0]),out);
                    else if(tool==2){
                        if(w.frames*w.channels>16_000_000)throw new IOException("Trim this track before changing pitch or speed.");
                        short[] v=StudioDsp.pitchSpeed(LocalAudio.read(w,w.frames),w.channels,w.rate,a,b);LocalAudio.write(out,v,w.rate,w.channels);
                    }else if(tool==7){
                        if(take==null)throw new IOException("Record your voice first.");
                        if(w.frames*w.channels>16_000_000)throw new IOException("Trim the backing track before making a mix.");
                        try(WavEdit m=new WavEdit(take)){
                            short[] speech=LocalAudio.read(m,m.frames);
                            if(vocalShift!=0)speech=StudioDsp.pitchSpeed(speech,m.channels,m.rate,vocalShift,1);
                            speech=ToolEdits.voiceEffects(speech,m.channels,m.rate,bass,middle,treble,echo);
                            speech=StudioDsp.resample(speech,m.channels,(int)Math.max(1,Math.round((speech.length/m.channels)*(double)w.rate/m.rate)));
                            short[] mix=StudioDsp.mix(LocalAudio.read(w,w.frames),speech,w.channels,m.channels,(int)Math.round(c*w.rate/1000),a/100,b/100);
                            LocalAudio.write(out,mix,w.rate,w.channels);
                        }
                    }
                }
                final File ready=out;out=null;
                post(()->{clearResult();result=ready;note("Ready to preview or save.");});
            }finally{for(WavEdit f:opened)try{f.close();}catch(IOException ignored){}for(File f:temporary)f.delete();if(out!=null)out.delete();}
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
    private static AudioRecord openMic(boolean stereo)throws IOException{
        for(int channels:stereo?new int[]{2,1}:new int[]{1}){
            int mask=channels==2?AudioFormat.CHANNEL_IN_STEREO:AudioFormat.CHANNEL_IN_MONO;
            for(int hz:new int[]{48000,44100,16000}){
                AudioRecord candidate=null;
                try{
                    int min=AudioRecord.getMinBufferSize(hz,mask,AudioFormat.ENCODING_PCM_16BIT);if(min<=0)continue;
                    candidate=new AudioRecord(MediaRecorder.AudioSource.MIC,hz,mask,AudioFormat.ENCODING_PCM_16BIT,Math.max(min*2,8192));
                    if(candidate.getState()!=AudioRecord.STATE_INITIALIZED)continue;
                    candidate.startRecording();
                    if(candidate.getRecordingState()==AudioRecord.RECORDSTATE_RECORDING){AudioRecord ready=candidate;candidate=null;return ready;}
                }catch(IllegalArgumentException|IllegalStateException ignored){}
                finally{if(candidate!=null)candidate.release();}
            }
        }
        throw new IOException("Couldn't start the microphone. Close other recording apps and try again.");
    }
    private void capture(){
        final boolean preferStereo=stereoMic.isChecked();
        recording=true;recStart=android.os.SystemClock.elapsedRealtime();note("Starting microphone…");refresh();
        worker.execute(()->{
            File temp=null;AudioRecord mic=null;
            try {
                mic=openMic(preferStereo);
                final int hz=mic.getSampleRate(),ch=mic.getChannelCount();
                if(!recording)return;
                temp=File.createTempFile("take-",".wav",root);
                long total=0;
                try(RandomAccessFile out=new RandomAccessFile(temp,"rw")){
                    out.seek(44);short[] frame=new short[2048];byte[] bytes=new byte[4096];
                    final String micMode=ch==2?"Stereo":preferStereo?"Stereo not available · Mono":"Mono";
                    post(()->{
                        if(recording){note("Recording · "+micMode);if(backing!=null)try{backing.start();}catch(Exception e){stopTake();note("Couldn't start the backing track.");}}
                    });
                    long max=hz*ch*2L*180;
                    while(recording&&total<max){
                        int n=mic.read(frame,0,(int)Math.min(frame.length,(max-total)/2));
                        if(n<0)throw new IOException("Recording stopped unexpectedly.");
                        n-=n%ch;
                        for(int i=0;i<n;i++){bytes[2*i]=(byte)frame[i];bytes[2*i+1]=(byte)(frame[i]>>8);}
                        out.write(bytes,0,n*2);total+=n*2;
                    }
                    if(total<1024)throw new IOException("Recording is too short.");
                    out.seek(0);LocalAudio.wavHeader(out,total,hz,ch);
                }
                final File done=temp; final String duration=time(total/(2L*hz*ch));temp=null;
                post(()->{clearResult();if(voice!=null)voice.delete();voice=done;if(tool==6)result=done;recTime.setText(duration);
                    note(duration+(ch==2?" · Stereo":" · Mono")+(tool==6?" · Ready to preview or save.":" · Voice take ready. Build a mix or preview the take."));});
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
    private CheckBox checkBox(LinearLayout parent,String title){
        CheckBox box=new CheckBox(this);box.setText(title);box.setTextColor(INK);box.setMinHeight(dp(48));inputs.add(box);parent.addView(box,space(0));return box;
    }
    private interface SliderText { String value(int value); }
    private SeekBar slider(LinearLayout parent,String title,int max,int initial,SliderText text,Runnable changed){
        TextView caption=label(title+"   "+text.value(initial),14,INK,true);parent.addView(caption,space(8));
        SeekBar bar=new SeekBar(this);bar.setContentDescription(title);bar.setMax(max);bar.setProgress(initial);bar.setMinHeight(dp(48));bar.setTag(caption);
        bar.setProgressTintList(ColorStateList.valueOf(ACCENT));bar.setThumbTintList(ColorStateList.valueOf(ACCENT));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar view,int value,boolean fromUser){caption.setText(title+"   "+text.value(value));changed.run();}
            public void onStartTrackingTouch(SeekBar view){}
            public void onStopTrackingTouch(SeekBar view){}
        });
        inputs.add(bar);parent.addView(bar,space(0));return bar;
    }
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout.LayoutParams space(int top){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(top);return p;}
}
