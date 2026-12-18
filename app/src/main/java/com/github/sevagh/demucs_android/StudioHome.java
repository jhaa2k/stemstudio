package com.github.sevagh.demucs_android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Locale;

public final class StudioHome extends Activity {
    private static final int BG = Color.rgb(16,20,29);
    private static final int CARD = Color.rgb(29,35,50);
    private static final int TEXT = Color.rgb(246,247,254);
    private static final int MUTED = Color.rgb(181,191,212);
    private static final int LILAC = Color.rgb(206,190,255);
    private static final int VIOLET = Color.rgb(64,50,114);
    private final int[] accents = { LILAC,0xffaebfff,0xffa9e7d0,0xfffee0a3,0xfffac2cb,0xffbaf2fc,0xfffec1e6,0xffd2e8ae };
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        LinearLayout host = new LinearLayout(this);
        host.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        scroll.addView(host,new ScrollView.LayoutParams(-1,-2));
        LinearLayout page = col();
        int screen = getResources().getDisplayMetrics().widthPixels;
        host.addView(page,new LinearLayout.LayoutParams(Math.min(screen,dp(680)),-2));
        page.setPadding(dp(18),dp(20),dp(18),dp(22));
        page.addView(text("STEMSTUDIO  /  TOOLS",12,LILAC,true));
        page.addView(text("Audio workspace",32,TEXT,true), gap(6));
        page.addView(text("Nine offline tools, from quick edits to full stem separation.",15,MUTED,false),gap(4));

        LinearLayout hero=col();
        hero.setPadding(dp(16),dp(14),dp(16),dp(14));
        hero.setBackground(shape(VIOLET,20));
        hero.addView(text("PRIVATE BY DESIGN",12,LILAC,true));
        hero.addView(text("Your pocket audio studio",20,TEXT,true),gap(5));
        hero.addView(text("Pick a file, edit it here, and save your result. No account, upload, or browser.",14,TEXT,false),gap(4));
        hero.addView(button("Split a song",LILAC,BG, () -> open(1)),gap(10));
        page.addView(hero,gap(16));
        page.addView(text("EDIT & CREATE",12,LILAC,true),gap(20));
        final boolean oneColumn = getResources().getConfiguration().fontScale > 1.35f
                || getResources().getConfiguration().screenWidthDp < 340;
        for(int i=0;i<NAMES.length;i++){
            if(oneColumn||i==NAMES.length-1)page.addView(tile(i),gap(8));
            else{
                final LinearLayout row=new LinearLayout(this);
                LinearLayout.LayoutParams left=new LinearLayout.LayoutParams(0,-1,1f);left.rightMargin=dp(8);
                row.addView(tile(i),left);row.addView(tile(++i),new LinearLayout.LayoutParams(0,-1,1f));page.addView(row,gap(8));
            }
        }
        setContentView(scroll);
    }

    private static final String[] NAMES={"Vocal Remover","4-track Splitter","Pitch & Speed","Key & BPM","Audio Cutter","Audio Joiner","Voice Recorder","Karaoke","Tap Tempo"};
    private static final String[] DETAILS={"Karaoke & isolated vocal mixes","Vocals, drums, bass and other","Change pitch or tempo independently","Estimate musical key and tempo","Trim a range and add fades","Arrange and combine multiple files","Record, play and export a WAV","Sing over a backing track and mix","Find tempo by tapping the beat"};

    private LinearLayout tile(final int i) {
        LinearLayout c=col();c.setGravity(Gravity.CENTER_VERTICAL);c.setMinimumHeight(dp(88));
        c.setPadding(dp(13),dp(11),dp(13),dp(11));c.setBackground(ripple(CARD,16));c.setFocusable(true);
        c.setContentDescription(NAMES[i]+". "+DETAILS[i]);c.setOnClickListener(v -> open(i));
        c.addView(text(String.format(Locale.ROOT,"%02d",i+1),11,accents[i%accents.length],true));
        c.addView(text(NAMES[i],16,TEXT,true),gap(3));c.addView(text(DETAILS[i],13,MUTED,false),gap(3));return c;
    }
    private void open(int tool){
        if(tool==8){tapTempo();return;}
        if(tool<=1){startActivity(new Intent(this,MainActivity.class).putExtra("remover",tool==0));return;}
        startActivity(new Intent(this,NativeTools.class).putExtra("tool",tool));
    }

    private void tapTempo() {
        LinearLayout content=col();
        content.setPadding(dp(20),dp(8),dp(20),dp(12));
        final TextView bpm=text("— BPM",30,TEXT,true);
        bpm.setGravity(Gravity.CENTER);
        bpm.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        final TextView count=text("Tap at least 4 beats",14,MUTED,false);
        count.setGravity(Gravity.CENTER);
        final ArrayList<Long> intervals=new ArrayList<>();
        final long[] last = {-1L};
        content.addView(bpm,gap(4));
        content.addView(count,gap(4));
        content.addView(button("Tap the beat",LILAC,BG,() -> {
            final long now = SystemClock.elapsedRealtime();
            long elapsed = now-last[0];
            if (last[0] == -1 || elapsed > 2000) {
                intervals.clear();
                bpm.setText("— BPM");
                count.setText("1 beat · Keep tapping");
            } else if (elapsed < 200) {
                return;
            } else {
                intervals.add(elapsed);
                if (intervals.size() > 8) intervals.remove(0);
                if (intervals.size() >= 3) {
                    ArrayList<Long> sorted = new ArrayList<>(intervals);
                    Collections.sort(sorted);
                    int middle = sorted.size()/2;
                    double period = sorted.size()%2 == 0 ? (sorted.get(middle-1)+sorted.get(middle))/2.0 : sorted.get(middle);
                    bpm.setText(String.format(Locale.getDefault(),"%.1f BPM",60000.0/period));
                }
                count.setText(String.format(Locale.getDefault(),"%d recent beats",intervals.size()+1));
            }
            last[0]=now;
        }),gap(12));
        content.addView(button("Reset",CARD,TEXT,() -> {
            intervals.clear(); last[0] = -1L; bpm.setText("— BPM"); count.setText("Tap at least 4 beats");
        }),gap(6));
        new AlertDialog.Builder(this).setTitle("Tap tempo").setView(content)
            .setNegativeButton("Close",null).show();
    }

    private Button button(String title,int fill,int fg,Runnable click) {
        Button b=new Button(this);
        b.setAllCaps(false);
        b.setText(title);
        b.setTextColor(fg);
        b.setTextSize(15);
        b.setMinHeight(dp(48));
        b.setMinimumHeight(dp(48));
        b.setPadding(dp(12),dp(8),dp(12),dp(8));
        b.setBackground(ripple(fill,14));
        b.setOnClickListener(v -> click.run());
        return b;
    }
    private TextView text(String s,int size,int color,boolean bold) {
        TextView view=new TextView(this);
        view.setText(s);view.setTextSize(size);view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return view;
    }
    private GradientDrawable shape(int color,int radius) {
        GradientDrawable bg = new GradientDrawable();bg.setColor(color);bg.setCornerRadius(dp(radius));return bg;
    }
    private RippleDrawable ripple(int color,int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x35ffffff),shape(color,radius),null);
    }
    private LinearLayout col() { LinearLayout l = new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l; }
    private int dp(float n) { return Math.round(n*getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams gap(int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(top);return p;
    }
}
