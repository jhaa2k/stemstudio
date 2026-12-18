package com.github.sevagh.demucs_android;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import java.io.*;
import java.nio.ByteBuffer;
import java.util.concurrent.CancellationException;

final class LocalAudio {
    static final int MAX_BYTES=64*1024*1024;
    static final int RECORD_RATE=44100;
    private LocalAudio(){}
    static void check() { if(Thread.currentThread().isInterrupted())throw new CancellationException(); }
    static void wavHeader(DataOutput out,long bytes,int rate,int ch)throws IOException {
        if(bytes<0||bytes>MAX_BYTES||ch<1||ch>2||rate<8000||rate>192000)throw new IOException("Unsupported WAV format or size.");
        out.writeBytes("RIFF");out.writeInt(Integer.reverseBytes((int)bytes+36));
        out.writeBytes("WAVEfmt ");out.writeInt(Integer.reverseBytes(16));
        out.writeShort(Short.reverseBytes((short)1));out.writeShort(Short.reverseBytes((short)ch));
        out.writeInt(Integer.reverseBytes(rate));out.writeInt(Integer.reverseBytes(rate*ch*2));
        out.writeShort(Short.reverseBytes((short)(ch*2)));out.writeShort(Short.reverseBytes((short)16));
        out.writeBytes("data");out.writeInt(Integer.reverseBytes((int)bytes));
    }
    static void write(File dest,short[] data,int rate,int ch)throws IOException {
        try(DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(dest)))){
            wavHeader(out,data.length*2L,rate,ch);
            for(int i=0;i<data.length;i++){if((i&8191)==0)check();out.writeShort(Short.reverseBytes(data[i]));}
        }
    }
    static short[] read(WavEdit wav,long maxFrames)throws IOException{
        int n=(int)(Math.min(wav.frames,maxFrames)*wav.channels);
        short[] a=new short[n];wav.input.seek(wav.start);
        for(int i=0;i<n;i++){if((i&8191)==0)check();a[i]=Short.reverseBytes(wav.input.readShort());}
        return a;
    }
    static void copy(InputStream in,OutputStream out,long max)throws IOException {
        byte[] buf=new byte[65536]; long size=0;
        for(int n;(n=in.read(buf))!=-1;){check();size+=n;if(size>max)throw new IOException("This file is too large.");out.write(buf,0,n);}
    }
    static void decode(Context ctx,Uri uri,File dest)throws IOException { decode(ctx,uri,dest,0); }
    static void decode(Context ctx,Uri uri,File dest,int maxSeconds)throws IOException {
        if(!"content".equals(uri.getScheme())&&!"file".equals(uri.getScheme()))throw new IOException("Choose a local audio file.");
        File raw=File.createTempFile("input-",".audio",ctx.getCacheDir());
        try {
            try(InputStream in=ctx.getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(raw)){
                if(in==null)throw new IOException("Couldn't open this audio.");copy(in,out,MAX_BYTES);
            }
            decodeLocal(raw,dest,maxSeconds);
        }finally{raw.delete();}
    }
    static void decodeLocal(File raw,File dest,int maxSeconds)throws IOException {
        WavEdit parsed=null;
        try{parsed=new WavEdit(raw);}catch(IOException ignored){}
        if(parsed!=null){
            try(WavEdit wav=parsed; DataOutputStream out=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(dest)))){
                long frames=maxSeconds>0?Math.min(wav.frames,(long)wav.rate*maxSeconds):wav.frames;
                WavEdit.header(out,frames,wav);wav.copy(out,0,frames,false);
            }
            return;
        }
        decodeFile(raw,dest,maxSeconds);
    }
    private static void decodeFile(File src,File dest,int maxSeconds)throws IOException {
        MediaExtractor ex=new MediaExtractor();
        MediaCodec codec=null;
        try(RandomAccessFile out=new RandomAccessFile(dest,"rw")){
            ex.setDataSource(src.getAbsolutePath());int track=-1;
            for(int i=0;i<ex.getTrackCount();i++){
                String m=ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
                if(m!=null&&m.startsWith("audio/")){track=i;break;}
            }
            if(track<0)throw new IOException("Couldn't find a supported audio track.");
            ex.selectTrack(track);MediaFormat format=ex.getTrackFormat(track);
            format.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);
            codec=MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format,null,null,0);codec.start();
            out.setLength(0);out.seek(44);
            int rate=format.getInteger(MediaFormat.KEY_SAMPLE_RATE),ch=format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            boolean inputDone=false,done=false;long bytes=0,last=android.os.SystemClock.elapsedRealtime();
            byte[] buffer=new byte[65536];
            while(!done){
                check();
                if(!inputDone){
                    int i=codec.dequeueInputBuffer(4000);
                    if(i>=0){
                        ByteBuffer b=codec.getInputBuffer(i);
                        if(b==null)throw new IOException("Decoder input is unavailable.");
                        b.clear();int n=ex.readSampleData(b,0);
                        if(n<0){codec.queueInputBuffer(i,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);inputDone=true;}
                        else{codec.queueInputBuffer(i,0,n,Math.max(0,ex.getSampleTime()),0);ex.advance();}
                    }
                }
                int j=codec.dequeueOutputBuffer(info,4000);
                if(j==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat f=codec.getOutputFormat();
                    int r=f.getInteger(MediaFormat.KEY_SAMPLE_RATE),c=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    if(bytes>0&&(rate!=r||ch!=c))throw new IOException("This file changes sample format mid-track.");
                    rate=r;ch=c;
                    int pcm=f.containsKey(MediaFormat.KEY_PCM_ENCODING)?f.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
                    if(pcm!=AudioFormat.ENCODING_PCM_16BIT||ch<1||ch>2||rate<8000||rate>192000)throw new IOException("Use mono or stereo audio.");
                }else if(j>=0){
                    ByteBuffer b=codec.getOutputBuffer(j);
                    if(b!=null && info.size>0 && (info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                        long cap=maxSeconds>0?(long)maxSeconds*rate*ch*2:Long.MAX_VALUE;
                        int keep=(int)Math.min(info.size, Math.max(0,cap-bytes));
                        if(bytes+keep>MAX_BYTES)throw new IOException("Decoded audio is too large. Use a shorter file.");
                        b.position(info.offset);b.limit(info.offset+keep);
                        while(b.hasRemaining()){int n=Math.min(buffer.length,b.remaining());b.get(buffer,0,n);out.write(buffer,0,n);}
                        bytes+=keep;last=android.os.SystemClock.elapsedRealtime();
                        if(bytes>=cap)done=true;
                    }
                    done=done||(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;codec.releaseOutputBuffer(j,false);
                }
                if(android.os.SystemClock.elapsedRealtime()-last>15000)throw new IOException("Audio decoder stopped responding.");
            }
            if(bytes==0||ch<1||ch>2||bytes%(ch*2)!=0)throw new IOException("No playable samples.");
            out.seek(0);wavHeader(out,bytes,rate,ch);
        }catch(IllegalArgumentException|IllegalStateException e){throw new IOException("Android couldn't decode this audio file.",e);}
        finally{if(codec!=null)codec.release();ex.release();}
    }
    static void join(WavEdit[] in,File out)throws IOException {
        int rate=in[0].rate,ch=in[0].channels;long total=0;
        for(WavEdit w:in){
            long n=Math.round(w.frames*(double)rate/w.rate);total+=n*ch*2;
        }
        try(DataOutputStream os=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))){
            wavHeader(os,total,rate,ch);
            for(WavEdit w:in){
                if(w.rate==rate&&w.channels==ch){w.copy(os,0,w.frames,false);continue;}
                w.input.seek(w.start);
                int prev=-1,cur=-1;
                short[] a=new short[w.channels],b=new short[w.channels];
                long n=Math.round(w.frames*(double)rate/w.rate);
                for(long i=0;i<n;i++){
                    if((i&4095)==0)check();
                    double p=i*(double)w.rate/rate;int lo=Math.min((int)p,(int)w.frames-1),hi=Math.min(lo+1,(int)w.frames-1);
                    while(cur<hi){
                        System.arraycopy(b,0,a,0,a.length);prev=cur;cur++;
                        for(int c=0;c<b.length;c++)b[c]=Short.reverseBytes(w.input.readShort());
                    }
                    for(int c=0;c<ch;c++){
                        short[] first=prev==lo?a:b;
                        double x=channel(first,ch,c),y=channel(b,ch,c);
                        os.writeShort(Short.reverseBytes(StudioDsp.pcm(x+(y-x)*Math.max(0,p-lo))));
                    }
                }
            }
        }
    }
    private static double channel(short[] a,int outCh,int c){return outCh==1&&a.length==2?(a[0]+a[1])*.5:a[Math.min(c,a.length-1)];}
}
