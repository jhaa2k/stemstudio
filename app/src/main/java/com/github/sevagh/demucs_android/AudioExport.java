package com.github.sevagh.demucs_android;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.SystemClock;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Streaming AAC-LC export. Never retains an entire encoded recording in memory. */
final class AudioExport {
    private AudioExport() {}

    static void aac(WavEdit wav, File dest, int bitrate) throws IOException {
        if (bitrate < 64000 || bitrate > 320000) throw new IOException("Choose a valid AAC bitrate.");
        final String mime = MediaFormat.MIMETYPE_AUDIO_AAC;
        MediaCodec codec = null;
        MediaMuxer muxer = null;
        int track = -1;
        boolean ok = false;
        try {
            MediaFormat format = MediaFormat.createAudioFormat(mime, wav.rate, wav.channels);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate);
            codec = MediaCodec.createEncoderByType(mime);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            muxer = new MediaMuxer(dest.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            wav.input.seek(wav.start);
            byte[] chunk = new byte[16384];
            long frames = 0, last = SystemClock.elapsedRealtime();
            boolean sentEos = false, ended = false, wroteAudio = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!ended) {
                LocalAudio.check();
                if (!sentEos) {
                    int index = codec.dequeueInputBuffer(5000);
                    if (index >= 0) {
                        ByteBuffer in = codec.getInputBuffer(index);
                        if (in == null) throw new IOException("The AAC encoder has no input buffer.");
                        in.clear();
                        int count = (int) Math.min(wav.frames - frames,
                            Math.min(chunk.length, in.remaining()) / wav.align);
                        long timestamp = frames * 1_000_000L / wav.rate;
                        if (frames == wav.frames) {
                            codec.queueInputBuffer(index, 0, 0, timestamp, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            sentEos = true;
                        } else {
                            if (count <= 0) throw new IOException("The AAC encoder's input buffer is too small.");
                            int bytes = count * wav.align;
                            wav.input.readFully(chunk, 0, bytes);
                            in.put(chunk, 0, bytes);
                            codec.queueInputBuffer(index, 0, bytes, timestamp, 0);
                            frames += count;
                        }
                        last = SystemClock.elapsedRealtime();
                    }
                }
                int index = codec.dequeueOutputBuffer(info, 5000);
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    if (track >= 0) throw new IOException("The AAC format changed unexpectedly.");
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                } else if (index >= 0) {
                    try {
                        if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                            ByteBuffer audio = codec.getOutputBuffer(index);
                            if (audio == null || track < 0) throw new IOException("The AAC encoder did not return audio.");
                            audio.position(info.offset);
                            audio.limit(info.offset + info.size);
                            muxer.writeSampleData(track, audio, info);
                            wroteAudio = true;
                        }
                        ended = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    } finally {
                        codec.releaseOutputBuffer(index, false);
                    }
                    last = SystemClock.elapsedRealtime();
                }
                if (SystemClock.elapsedRealtime() - last > 15000)
                    throw new IOException("The AAC encoder stopped responding. Try WAV.");
            }
            if (!wroteAudio) throw new IOException("The AAC encoder returned no audio.");
            muxer.stop();
            ok = true;
        } catch (IllegalArgumentException | IllegalStateException e) {
            throw new IOException("AAC is unavailable for this sample rate on your phone. Choose WAV.", e);
        } finally {
            if (codec != null) try { codec.release(); } catch (RuntimeException ignored) {}
            if (muxer != null) try { muxer.release(); } catch (RuntimeException ignored) {}
            if (!ok) dest.delete();
        }
    }
}
