package com.github.sevagh.demucs_android;

import org.junit.Test;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import static org.junit.Assert.*;

public class ToolEditsTest {
    @Test public void removeMiddleJoinsOriginalSamplesInOrder()throws Exception{
        File src=File.createTempFile("source-",".wav"), out=File.createTempFile("edit-",".wav");
        try{
            LocalAudio.write(src,new short[]{11,-11,22,-22,33,-33,44,-44,55,-55},8000,2);
            try(WavEdit wav=new WavEdit(src)){ToolEdits.cut(wav,out,1,4,true,false,false);}
            try(WavEdit wav=new WavEdit(out)){assertEquals(2,wav.channels);assertEquals(2,wav.frames);
                assertArrayEquals(new short[]{11,-11,55,-55},LocalAudio.read(wav,wav.frames));}
        }finally{src.delete();out.delete();}
    }
    @Test public void fadesAreIndependentAndUseOutputEdges()throws Exception{
        File src=File.createTempFile("source-",".wav"), out=File.createTempFile("edit-",".wav");
        try{
            short[] signal=new short[20];Arrays.fill(signal,(short)1000);
            LocalAudio.write(src,signal,8000,1);
            try(WavEdit wav=new WavEdit(src)){ToolEdits.cut(wav,out,5,15,true,true,false);}
            try(WavEdit wav=new WavEdit(out)){short[] result=LocalAudio.read(wav,wav.frames);
                assertEquals(10,result.length);assertEquals(0,result[0]); assertEquals(1000,result[result.length-1]);}
            try(WavEdit wav=new WavEdit(src)){ToolEdits.cut(wav,out,5,15,false,false,true);}
            try(WavEdit wav=new WavEdit(out)){short[] result=LocalAudio.read(wav,wav.frames);
                assertEquals(1000,result[0]);assertEquals(0,result[result.length-1]);}
        }finally{src.delete();out.delete();}
    }
    @Test public void emptyEditIsRejectedBeforeWriting()throws Exception{
        File src=File.createTempFile("source-",".wav"), out=File.createTempFile("edit-",".wav");
        try{
            LocalAudio.write(src,new short[]{1,2,3},8000,1);
            try(WavEdit wav=new WavEdit(src)){
                try{ToolEdits.cut(wav,out,0,3,true,false,false);fail("accepted removal of entire track");}
                catch(IOException expected){assertEquals(0,out.length());}
            }
        }finally{src.delete();out.delete();}
    }
    @Test public void flatEffectsPreserveSamplesAndReverbAddsTail() {
        short[] input=new short[1600];input[0]=20000;
        assertArrayEquals(input,ToolEdits.voiceEffects(input,1,8000,0,0,0,0));
        short[] wet=ToolEdits.voiceEffects(input,1,8000,0,0,0,80);
        assertEquals(input.length,wet.length);assertEquals(0,wet[215]);assertTrue(wet[216]>3000);assertTrue(wet[432]>500);
    }
}
