package com.github.sevagh.demucs_android;

import android.content.Context;
import java.io.File;
import java.io.IOException;

/** Small synthetic mix for trying the offline engine without supplying a song. */
final class StudioDemo {
    private StudioDemo() {}
    static synchronized File file(Context context) throws IOException {
        int rate = 16000, samples = 48000;
        File file = new File(context.getCacheDir(), "stemstudio-demo.wav");
        if (file.length() == 44L + samples * 2L) return file;
        short[] pcm = new short[samples];
        double tau = Math.PI * 2;
        double[] chords = {261.626, 293.665, 329.628, 349.228, 293.665, 261.626};
        for (int i = 0; i < samples; i++) {
            double time = i / (double)rate, beat = time % .5, note = chords[i / 8000];
            double b = .20 * Math.exp(-5 * beat) * Math.sin(tau * note * .25 * time);
            double d = .30 * Math.exp(-30 * beat) * Math.sin(tau * (66 * beat + 2 * (1 - Math.exp(-25 * beat))));
            double m = .16 * Math.sin(tau * note * time) + .08 * Math.sin(tau * note * 1.5 * time);
            double fade = Math.min(1, Math.min(time * 40, (3 - time) * 40));
            pcm[i] = (short) Math.round(fade * (b + d + m) * 32767);
        }
        File tmp = File.createTempFile("demo-", ".wav", context.getCacheDir());
        try {
            LocalAudio.write(tmp, pcm, rate, 1);
            if (!tmp.renameTo(file)) throw new IOException("Couldn't prepare the demo clip.");
        } finally {
            tmp.delete();
        }
        return file;
    }
}
