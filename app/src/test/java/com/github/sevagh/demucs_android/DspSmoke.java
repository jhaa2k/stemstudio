package com.github.sevagh.demucs_android;
import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;

public final class DspSmoke {
    static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
    static short[] tone(int rate,int seconds,double hz){
        short[] a=new short[rate*seconds];
        for(int i=0;i<a.length;i++)a[i]=(short)(9000*Math.sin(2*Math.PI*i*hz/rate));
        return a;
    }
    static double frequency(short[] a,int from,int length,int rate){
        int c=0;
        for(int i=from+1;i<from+length;i++)if(a[i]>=0&&a[i-1]<0)c++;
        return c*rate/(double)(length-1);
    }
    public static void main(String...args)throws Exception{
        final int rate=16000;
        short[] input=tone(rate,4,440);
        check(Arrays.equals(input,StudioDsp.pitchSpeed(input,1,rate,0,1)),"identity");
        short[] faster=StudioDsp.pitchSpeed(input,1,rate,0,1.5);
        check(Math.abs(faster.length-input.length/1.5)<1,"speed duration");
        check(Math.abs(frequency(faster,4000,8000,rate)-440)<12,"speed preserves pitch");
        short[] octave=StudioDsp.pitchSpeed(input,1,rate,12,1);
        check(octave.length==input.length,"pitch preserves duration");
        check(Math.abs(frequency(octave,6000,8000,rate)-880)<14,"pitch raises an octave");
        check(Arrays.equals(StudioDsp.mix(new short[]{100,200,300},new short[]{500,600},1,1,1,1,1),new short[]{100,700,900}),"mix offset");
        check(StudioDsp.mix(new short[]{28000},new short[]{24000},1,1,0,1,1)[0]==32767,"clip safely");
        short[] beats=new short[rate*12];
        for(int i=0;i<beats.length;i++){
            int phase=i%(rate/2);
            if(phase<600)beats[i]=(short)(27000*Math.sin(i*.41)*Math.exp(-phase/170.0));
        }
        StudioDsp.Analysis tempo=StudioDsp.analyze(beats,1,rate);
        check(Math.abs(tempo.bpm-120)<=5,"detect 120bpm, got "+tempo.bpm);
        short[] chord=new short[rate*6];
        for(int i=0;i<chord.length;i++){
            double t=i*2*Math.PI/rate;
            chord[i]=(short)(8500*Math.sin(t*261.626)+4000*Math.sin(t*329.628)+3600*Math.sin(t*391.995));
        }
        StudioDsp.Analysis key=StudioDsp.analyze(chord,1,rate);
        check(key.key.equals("C major"),"detect C major, got "+key.key);
        File dir=Files.createTempDirectory("stem-smoke").toFile();
        try{
            File in=new File(dir,"a.wav"),trim=new File(dir,"trim.wav"),b=new File(dir,"b.wav"),join=new File(dir,"join.wav");
            LocalAudio.write(in,input,rate,1);
            LocalAudio.write(b,tone(8000,2,880),8000,1);
            try(WavEdit w=new WavEdit(in);WavEdit second=new WavEdit(b);
                DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(trim)))){
                WavEdit.header(out,rate,w);w.copy(out,rate,rate,true);out.flush();
                LocalAudio.join(new WavEdit[]{w,second},join);
            }
            try(WavEdit w=new WavEdit(trim);WavEdit j=new WavEdit(join)){
                short[] end=LocalAudio.read(w,w.frames);
                check(w.frames==rate&&end[end.length-1]==0,"trim duration and fade");
                check(j.rate==rate&&j.frames==rate*6,"join normalized sample rate");
                short[] merged=LocalAudio.read(j,j.frames);
                check(Math.abs(frequency(merged,rate*4+1000,8000,rate)-880)<10,"join preserves normalized pitch");
            }
        }finally{for(File f:dir.listFiles())f.delete();dir.delete();}
        System.out.println("PASS: independent pitch/speed, mix, tempo, key, WAV trim/fades and normalized join");
    }
}
