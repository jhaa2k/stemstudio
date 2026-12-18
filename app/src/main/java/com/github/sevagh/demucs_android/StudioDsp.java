package com.github.sevagh.demucs_android;

import java.util.Arrays;

final class StudioDsp {
    private StudioDsp() {}
    static short pcm(double v) { return (short)Math.max(-32768,Math.min(32767,Math.round(v))); }
    private static int frames(short[] v,int ch) {
        if(ch<1||ch>2||v.length==0||v.length%ch!=0) throw new IllegalArgumentException("Invalid mono/stereo audio");
        return v.length/ch;
    }
    static short[] resample(short[] v,int ch,int n) {
        int f=frames(v,ch);
        if(n<1) throw new IllegalArgumentException("Empty output");
        if(n==f) return v;
        short[] o=new short[Math.multiplyExact(n,ch)];
        double ratio=(double)f/n;
        for(int i=0;i<n;i++){
            double p=i*ratio; int lo=Math.min((int)p,f-1), hi=Math.min(lo+1,f-1);
            double t=p-lo;
            for(int c=0;c<ch;c++) o[i*ch+c]=pcm(v[lo*ch+c]+(v[hi*ch+c]-v[lo*ch+c])*t);
        }
        return o;
    }
    // WSOLA: align waveform before overlapping adjacent grains. Pitch and speed are independent.
    static short[] stretch(short[] v,int ch,int rate,int n) {
        int f=frames(v,ch);
        if(n==f) return v;
        int grain=Math.max(32,rate/25), hop=grain/2, seek=Math.max(4,rate/160);
        if(f<grain || n<grain) return resample(v,ch,n);
        short[] o=new short[Math.multiplyExact(n,ch)];
        System.arraycopy(v,0,o,0,Math.min(grain,n)*ch);
        double ratio=(double)f/n;
        for(int out=hop;out<n;out+=hop){
            if(Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            int expected=Math.min(f-grain,(int)Math.round(out*ratio)), best=expected;
            double bestScore=-Double.MAX_VALUE;
            int span=Math.min(hop,n-out);
            for(int cand=Math.max(0,expected-seek);cand<=Math.min(f-grain,expected+seek);cand+=4){
                double dot=0,a2=1,b2=1;
                for(int j=0;j<span;j+=8) for(int c=0;c<ch;c++){
                    double a=o[(out+j)*ch+c],b=v[(cand+j)*ch+c];
                    dot+=a*b;a2+=a*a;b2+=b*b;
                }
                double score=dot/Math.sqrt(a2*b2)-0.025*Math.abs(cand-expected)/seek;
                if(score>bestScore){bestScore=score;best=cand;}
            }
            for(int j=0;j<Math.min(grain,n-out);j++) {
                double q=j>=hop?1.0:(double)j/hop;
                for(int c=0;c<ch;c++){
                    int k=(out+j)*ch+c;
                    o[k]=pcm(o[k]*(1-q)+v[(best+j)*ch+c]*q);
                }
            }
        }
        return o;
    }
    static short[] pitchSpeed(short[] v,int ch,int rate,double semitones,double speed) {
        int f=frames(v,ch);
        if(!Double.isFinite(semitones)||!Double.isFinite(speed)||Math.abs(semitones)>12||speed<.5||speed>2)
            throw new IllegalArgumentException("Use ±12 semitones and 0.50–2.00×");
        int n=Math.max(1,(int)Math.round(f/speed));
        int r=Math.max(1,(int)Math.round(f/Math.pow(2,semitones/12)));
        if(Math.max(n,r)*(long)ch>16_000_000L) throw new IllegalArgumentException("Shorten the clip before changing pitch or speed");
        return stretch(resample(v,ch,r),ch,rate,n);
    }
    static short[] mix(short[] band,short[] voice,int ch,int voiceCh,int lag,double bandGain,double voiceGain) {
        int bg=frames(band,ch), mic=frames(voice,voiceCh);
        if(!Double.isFinite(bandGain)||!Double.isFinite(voiceGain)||bandGain<0||voiceGain<0||bandGain>2||voiceGain>2)
            throw new IllegalArgumentException("Use 0–200% gain");
        if(Math.abs((long)lag)>48000L*5) throw new IllegalArgumentException("Offset is too large");
        int n=Math.max(bg,mic+lag); if(n*(long)ch>16_000_000) throw new IllegalArgumentException("Mix is too long");
        short[] out=new short[n*ch];
        for(int i=0;i<n;i++) for(int c=0;c<ch;c++){
            int j=i-lag;
            double a=i<bg?band[i*ch+c]*bandGain:0;
            double x=0;
            if(j>=0&&j<mic) x=(ch==1&&voiceCh==2?(voice[j*2]+voice[j*2+1])*.5:voice[j*voiceCh+Math.min(c,voiceCh-1)])*voiceGain;
            out[i*ch+c]=pcm(a+x);
        }
        return out;
    }
    static final class Analysis {
        final int bpm; final String key; final boolean harmonic;
        Analysis(int bpm,String key,boolean harmonic){this.bpm=bpm;this.key=key;this.harmonic=harmonic;}
    }
    static Analysis analyze(short[] v,int ch,int rate) {
        int f=frames(v,ch);
        int step=Math.max(1,rate/12000);
        double hz=(double)rate/step;
        int n=2048, hop=256, count=Math.max(0,(Math.min(f,30*rate)/step-n)/hop+1);
        if(f<rate*2||count<12) throw new IllegalArgumentException("Choose at least 2 seconds of audio");
        double[] re=new double[n],im=new double[n],win=new double[n],prev=new double[n/2],chroma=new double[12],flux=new double[count];
        for(int i=0;i<n;i++) win[i]=.5-.5*Math.cos(2*Math.PI*i/(n-1));
        for(int k=0;k<count;k++){
            if(Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
            Arrays.fill(im,0);
            int at=k*hop*step;
            for(int j=0;j<n;j++){
                int p=(at+j*step)*ch;
                if(p+ch>v.length){ re[j]=0;continue; }
                double a=0;for(int c=0;c<ch;c++)a+=v[p+c];
                re[j]=a/ch/32768*win[j];
            }
            fft(re,im);
            for(int j=1;j<n/2;j++){
                double mag=Math.hypot(re[j],im[j]);
                double m=Math.log1p(mag);
                double h=j*hz/n;
                if(h<=3000 && k>0) flux[k]+=Math.max(0,m-prev[j])*(h<200?1.8:1);
                prev[j]=m;
                if(h<55||h>2000||mag<.06||j+1>=n/2)continue;
                double left=Math.hypot(re[j-1],im[j-1]),right=Math.hypot(re[j+1],im[j+1]);
                if(mag<left||mag<right)continue;
                double den=left-2*mag+right;
                double offset=den==0?0:Math.max(-.5,Math.min(.5,.5*(left-right)/den));
                int midi=(int)Math.round(69+12*Math.log((j+offset)*hz/n/440)/Math.log(2));
                chroma[Math.floorMod(midi,12)]+=mag;
            }
        }
        double sum=0;for(double x:flux)sum+=x;
        double mean=sum/flux.length;
        int bpm=0, bestLag=0;double peak=0;
        if(mean>.005){
            for(int lag=(int)(60*hz/(hop*205));lag<=Math.min(count/2,60*hz/(hop*55));lag++){
                double cross=0,a=1e-9,b=1e-9;
                for(int j=lag;j<count;j++){
                    double x=Math.max(0,flux[j]-mean),y=Math.max(0,flux[j-lag]-mean);
                    cross+=x*y;a+=x*x;b+=y*y;
                }
                double vBpm=60*hz/(hop*lag);
                double score=cross/Math.sqrt(a*b)-.06*Math.abs(Math.log(vBpm/120));
                if(score>peak){peak=score;bestLag=lag;}
            }
            if(peak>.20) bpm=(int)Math.round(60*hz/(hop*bestLag));
        }
        final double[] major={6.35,2.23,3.48,2.33,4.38,4.09,2.52,5.19,2.39,3.66,2.29,2.88};
        final double[] minor={6.33,2.68,3.52,5.38,2.60,3.53,2.54,4.75,3.98,2.69,3.34,3.17};
        final String[] names={"C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B"};
        String key="Undetermined"; double best=-1;
        double total=0; for(double x:chroma)total+=x;
        if(total>1) for(int root=0;root<12;root++)for(int mode=0;mode<2;mode++){
            double score=correlate(chroma,mode==0?major:minor,root);
            if(score>best){best=score;key=names[root]+(mode==0?" major":" minor");}
        }
        return new Analysis(bpm,best>.32?key:"Undetermined",best>.32);
    }
    private static double correlate(double[] a,double[] b,int root) {
        double ma=0,mb=0;for(int i=0;i<12;i++){ma+=a[i];mb+=b[i];}ma/=12;mb/=12;
        double dot=0,a2=1e-9,b2=1e-9;
        for(int i=0;i<12;i++){double x=a[(root+i)%12]-ma,y=b[i]-mb;dot+=x*y;a2+=x*x;b2+=y*y;}
        return dot/Math.sqrt(a2*b2);
    }
    private static void fft(double[] r,double[] im){
        int n=r.length;
        for(int i=1,j=0;i<n;i++){
            int x=n>>1;while((j&x)!=0){j^=x;x>>=1;}j^=x;
            if(i<j){double t=r[i];r[i]=r[j];r[j]=t;}
        }
        for(int len=2;len<=n;len<<=1){
            double d= -2*Math.PI/len, wr=Math.cos(d),wi=Math.sin(d);
            for(int i=0;i<n;i+=len){
                double x=1,y=0;
                for(int j=0;j<len/2;j++){
                    int a=i+j,b=a+len/2;
                    double tr=x*r[b]-y*im[b],ti=x*im[b]+y*r[b];
                    r[b]=r[a]-tr;im[b]=im[a]-ti;r[a]+=tr;im[a]+=ti;
                    double t=x*wr-y*wi;y=x*wi+y*wr;x=t;
                }
            }
        }
    }
}
