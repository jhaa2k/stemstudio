package com.github.sevagh.demucs_android;

import java.io.*;
import java.util.List;

final class WavEdit implements Closeable {
    final RandomAccessFile input;
    final int rate, channels, align;
    final long start, frames;
    WavEdit(File file) throws IOException {
        input = new RandomAccessFile(file,"r");
        int hz=0,ch=0,bytes=0;
        long data=-1,size=0;
        try {
            if (input.readInt()!=0x52494646) throw new IOException("Pick a PCM WAV file.");
            input.readInt();
            if(input.readInt()!=0x57415645) throw new IOException("Pick a PCM WAV file.");
            while(input.getFilePointer()+8<=input.length()) {
                int id=input.readInt(); long n=Integer.toUnsignedLong(Integer.reverseBytes(input.readInt()));
                long at=input.getFilePointer();
                if(n>input.length()-at) throw new IOException("Incomplete WAV file.");
                if(id==0x666d7420) {
                    if(n<16 || u16()!=1) throw new IOException("Use an uncompressed 16-bit PCM WAV.");
                    ch=u16();hz=Integer.reverseBytes(input.readInt());input.readInt();bytes=u16();
                    if(u16()!=16 || ch<1 || ch>2 || hz<8000 || hz>192000 || bytes!=ch*2)
                        throw new IOException("Use a mono or stereo 16-bit PCM WAV.");
                } else if(id==0x64617461) {
                    data=at;size=n;break;
                }
                input.seek(at+n+(n&1L));
            }
            if(data<0 || bytes==0 || size==0 || size%bytes!=0) throw new IOException("No usable audio samples.");
        } catch (Exception e) {
            input.close();
            if(e instanceof IOException) throw (IOException)e;
            throw new IOException("Invalid WAV.",e);
        }
        rate=hz;channels=ch;align=bytes;start=data;frames=size/bytes;
    }
    private int u16() throws IOException { return Short.toUnsignedInt(Short.reverseBytes(input.readShort())); }
    static void header(DataOutputStream out,long frames,WavEdit sample) throws IOException {
        long bytes=frames*sample.align;
        if(bytes<1 || bytes>0xffffffffL-36) throw new IOException("WAV is too large.");
        out.writeBytes("RIFF");out.writeInt(Integer.reverseBytes((int)(bytes+36)));
        out.writeBytes("WAVEfmt ");out.writeInt(Integer.reverseBytes(16));
        out.writeShort(Short.reverseBytes((short)1));out.writeShort(Short.reverseBytes((short)sample.channels));
        out.writeInt(Integer.reverseBytes(sample.rate));out.writeInt(Integer.reverseBytes(sample.rate*sample.align));
        out.writeShort(Short.reverseBytes((short)sample.align));out.writeShort(Short.reverseBytes((short)16));
        out.writeBytes("data");out.writeInt(Integer.reverseBytes((int)bytes));
    }
    void copy(OutputStream out,long from,long count,boolean fade) throws IOException {
        if(from<0 || count<1 || count>frames-from) throw new IOException("Pick a valid range.");
        input.seek(start+from*align);
        byte[] buf=new byte[32768];
        long pos=0, fadeFrames=Math.min(rate/2L,(count-1)/2);
        while(pos<count) {
            LocalAudio.check();
            int n=(int)Math.min(buf.length/align,count-pos);
            input.readFully(buf,0,n*align);
            if(fade && fadeFrames>0) for(int f=0;f<n;f++) {
                long distance=Math.min(pos+f,count-1-pos-f);
                if(distance>=fadeFrames) continue;
                double gain=distance/(double)fadeFrames;
                for(int c=0;c<channels;c++) {
                    int i=f*align+c*2;
                    short value=(short)((buf[i]&255)|(buf[i+1]<<8));
                    short shaped=(short)Math.round(value*gain);
                    buf[i]=(byte)shaped;buf[i+1]=(byte)(shaped>>8);
                }
            }
            out.write(buf,0,n*align);
            pos+=n;
        }
    }
    static void join(OutputStream stream,List<WavEdit> files) throws IOException {
        WavEdit first=files.get(0);long frames=0;
        for(WavEdit f:files) {
            if(f.rate!=first.rate || f.channels!=first.channels) throw new IOException("WAVs must have the same sample rate and channel count.");
            frames+=f.frames;
        }
        DataOutputStream out=new DataOutputStream(stream);
        header(out,frames,first);
        for(WavEdit f:files) f.copy(out,0,f.frames,false);
    }
    @Override public void close() throws IOException { input.close(); }
}
