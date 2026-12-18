package com.github.sevagh.demucs_android;

import java.io.*;

final class ToolEdits {
    private ToolEdits(){}
    static void cut(WavEdit w,File out,long first,long end,boolean remove,boolean fadeIn,boolean fadeOut)throws IOException{
        if(first<0||first>=end||end>w.frames)throw new IOException("End must follow start and stay inside the track.");
        long keep=remove?w.frames-(end-first):end-first;
        if(keep<=0)throw new IOException("Leave some audio outside the selected range.");
        try(DataOutputStream os=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(out)))){
            WavEdit.header(os,keep,w);
            if(remove){
                if(first>0)segment(w,os,0,first,0,keep,fadeIn,fadeOut);
                if(end<w.frames)segment(w,os,end,w.frames-end,first,keep,fadeIn,fadeOut);
            } else segment(w,os,first,keep,0,keep,fadeIn,fadeOut);
        }
    }
    private static void segment(WavEdit w,OutputStream out,long offset,long count,long written,long total,
                                boolean fadeIn,boolean fadeOut)throws IOException{
        if(!fadeIn&&!fadeOut){w.copy(out,offset,count,false);return;}
        long fade=Math.min(w.rate/2L,(total-1)/2);
        w.input.seek(w.start+offset*w.align);
        byte[] bytes=new byte[32768];
        for(long done=0;done<count;){
            LocalAudio.check();
            int n=(int)Math.min(bytes.length/w.align,count-done);w.input.readFully(bytes,0,n*w.align);
            for(int i=0;i<n&&fade>0;i++){
                long pos=written+done+i;double gain=1;
                if(fadeIn&&pos<fade)gain=pos/(double)fade;
                if(fadeOut&&total-1-pos<fade)gain=Math.min(gain,(total-1-pos)/(double)fade);
                if(gain>=1)continue;
                for(int c=0;c<w.channels;c++){
                    int j=i*w.align+c*2;int s=(short)((bytes[j]&255)|(bytes[j+1]<<8));
                    int v=(int)Math.round(s*gain);bytes[j]=(byte)v;bytes[j+1]=(byte)(v>>8);
                }
            }
            out.write(bytes,0,n*w.align);done+=n;
        }
    }
    // Three-band EQ and damped, stereo-offset feedback delay. Preserve sample count.
    static short[] voiceEffects(short[] data,int channels,int rate,int low,int mid,int high,int reverb){
        if(low==0&&mid==0&&high==0&&reverb==0)return data;
        short[] out=new short[data.length];
        double a=1-Math.exp(-2*Math.PI*220/rate),b=1-Math.exp(-2*Math.PI*3000/rate);
        double lg=Math.pow(10,low/20d),mg=Math.pow(10,mid/20d),hg=Math.pow(10,high/20d),wet=reverb*.006;
        double[] slow=new double[channels],fast=new double[channels],damp=new double[channels];
        double[][] delay=new double[channels][];int[] cursor=new int[channels];
        for(int c=0;c<channels;c++)delay[c]=new double[Math.max(1,(int)(rate*(c==0?.027:.036)))];
        for(int p=0;p<data.length;p+=channels){
            if((p&8191)==0)LocalAudio.check();
            for(int c=0;c<channels;c++){
                double x=data[p+c];slow[c]+=a*(x-slow[c]);fast[c]+=b*(x-fast[c]);
                double v=slow[c]*lg+(fast[c]-slow[c])*mg+(x-fast[c])*hg;
                int j=cursor[c];double echo=delay[c][j];
                damp[c]+=.4*(echo-damp[c]);delay[c][j]=v+damp[c]*.62;
                cursor[c]=(j+1)%delay[c].length;
                out[p+c]=(short)Math.max(-32768,Math.min(32767,Math.round(v*(1-wet*.30)+echo*wet)));
            }
        }
        return out;
    }
}
