package com.github.sevagh.demucs_android;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import java.io.IOException;

final class ToolWaveform extends View {
    static final int BINS=220;
    interface Gesture { void change(float where, boolean start, boolean end); }
    private float[] peaks;
    private float left,right=1,play=-1;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private Gesture gesture;

    ToolWaveform(Context context) { super(context); }
    void update(float[] peaks) { this.peaks=peaks; invalidate(); }
    void range(float left,float right) { this.left=left; this.right=right; invalidate(); }
    void cursor(float where) { if(play!=where){play=where;invalidate();} }
    void gesture(Gesture gesture) { this.gesture=gesture; }
    private float pad(){return 10*getResources().getDisplayMetrics().density;}
    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        float l=pad(),w=Math.max(1,getWidth()-2*l),h=getHeight(),m=h/2;
        p.setColor(0xff10141d);c.drawRoundRect(0,0,getWidth(),h,14,14,p);
        if(peaks==null) return;
        p.setColor(0xff322a49);c.drawRect(l+left*w,0,l+right*w,h,p);
        p.setStrokeWidth(Math.max(1,w/BINS*.67f));
        for(int i=0;i<peaks.length;i++){
            float t=(i+.5f)/peaks.length,x=l+w*t,a=Math.max(1,peaks[i]*(m-7));
            p.setColor(t>=left&&t<=right?0xffcebeff:0xff71768c);c.drawLine(x,m-a,x,m+a,p);
        }
        p.setStrokeWidth(2*getResources().getDisplayMetrics().density);
        p.setColor(0xffcebeff);c.drawLine(l+left*w,0,l+left*w,h,p);c.drawLine(l+right*w,0,l+right*w,h,p);
        if(play>=0){p.setColor(0xffffffff);c.drawLine(l+play*w,0,l+play*w,h,p);}
    }
    @Override public boolean onTouchEvent(MotionEvent e){
        if(peaks==null||gesture==null||!isEnabled())return false;
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_CANCEL){getParent().requestDisallowInterceptTouchEvent(false);return true;}
        if(action!=MotionEvent.ACTION_MOVE&&action!=MotionEvent.ACTION_DOWN&&action!=MotionEvent.ACTION_UP)return true;
        if(action==MotionEvent.ACTION_DOWN)getParent().requestDisallowInterceptTouchEvent(true);
        if(action==MotionEvent.ACTION_UP)getParent().requestDisallowInterceptTouchEvent(false);
        float w=Math.max(1,getWidth()-2*pad()),x=Math.max(0,Math.min(1,(e.getX()-pad())/w));
        gesture.change(x,action==MotionEvent.ACTION_DOWN,action==MotionEvent.ACTION_UP);
        if(action==MotionEvent.ACTION_UP)performClick();
        return true;
    }
    @Override public boolean performClick(){super.performClick();return true;}

    static float[] read(WavEdit wav)throws IOException {
        float[] out=new float[BINS];
        // Sample small windows across the entire track, allocating no full-track arrays.
        byte[] bytes=new byte[512*wav.align]; int max=0;
        final int windows=8;
        for(int i=0;i<BINS;i++){
            LocalAudio.check();
            long a=i*wav.frames/BINS,b=(i+1L)*wav.frames/BINS;
            if(b<=a)b=Math.min(wav.frames,a+1);
            int peak=0;
            for(int k=0;k<windows;k++){
                long from=a+(b-a)*k/windows,to=a+(b-a)*(k+1)/windows;
                if(to<=from)continue;
                int n=(int)Math.min(512,to-from);
                wav.input.seek(wav.start+(from+(to-from-n)/2)*wav.align);
                wav.input.readFully(bytes,0,n*wav.align);
                for(int j=0;j<n*wav.align;j+=2)peak=Math.max(peak,Math.abs((int)(short)((bytes[j]&255)|(bytes[j+1]<<8))));
            }
            out[i]=peak;max=Math.max(max,peak);
        }
        if(max>0){float scale=1f/Math.max(2048,max);for(int i=0;i<BINS;i++)out[i]=(float)Math.sqrt(out[i]*scale);}
        return out;
    }
}
