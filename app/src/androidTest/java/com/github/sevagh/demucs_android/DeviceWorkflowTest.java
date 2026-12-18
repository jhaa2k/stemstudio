package com.github.sevagh.demucs_android;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import org.junit.Test;
import java.io.File;
import java.util.regex.Pattern;
import static org.junit.Assert.*;

public final class DeviceWorkflowTest {
    @Test public void mobileLibraryAndNativeSplitter() throws Exception {
        Instrumentation inst = InstrumentationRegistry.getInstrumentation();
        Context context = inst.getTargetContext();
        UiDevice device = UiDevice.getInstance(inst);
        device.wakeUp();
        device.executeShellCommand("wm dismiss-keyguard");
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        assertNotNull(launch);
        context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK | Intent.FLAG_ACTIVITY_NEW_TASK));
        UiObject2 splitter = device.wait(Until.findObject(By.text("Split a song")), 12000);
        assertNotNull("Split entry is visible", splitter);
        splitter.click();
        UiObject2 sample = device.wait(Until.findObject(By.text(Pattern.compile("(?i).*demo.*"))), 8000);
        if (sample == null) {
            device.swipe(device.getDisplayWidth()/2, device.getDisplayHeight()*3/4,
                    device.getDisplayWidth()/2, device.getDisplayHeight()/3, 24);
            sample = device.wait(Until.findObject(By.text(Pattern.compile("(?i).*demo.*"))), 5000);
        }
        assertNotNull("Offline demo is visible", sample);
        sample.click();
        long started = android.os.SystemClock.elapsedRealtime();
        while (android.os.SystemClock.elapsedRealtime() - started < 240000) {
            String session = context.getSharedPreferences("studio", Context.MODE_PRIVATE).getString("session", null);
            if (session != null) {
                long expected = -1;
                for (String stem : new String[]{"vocals","drums","bass","other"}) {
                    try (Wave wave = new Wave(new File(new File(context.getFilesDir(),session),stem+".wav"))) {
                        assertTrue(wave.getFrames() > 0);
                        if (expected >= 0) assertEquals(expected, wave.getFrames());
                        expected = wave.getFrames();
                    }
                }
                device.pressBack();
                return;
            }
            Thread.sleep(1500);
        }
        fail("The in-app demo did not produce its four aligned stems.");
    }

    @Test public void localM4aExportCanBeDecodedAgain() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File encoded = File.createTempFile("device-", ".m4a", context.getCacheDir());
        File decoded = File.createTempFile("device-", ".wav", context.getCacheDir());
        try {
            int rate = 44100;
            short[] waveform = new short[rate];
            for (int i = 0; i < waveform.length; i++) waveform[i] = (short)(9000 * Math.sin(i*440*2*Math.PI/rate));
            LocalAudio.write(decoded, waveform, rate, 1);
            try (WavEdit wave = new WavEdit(decoded)) { AudioExport.aac(wave, encoded, 96000); }
            assertTrue(encoded.length() > 1024);
            LocalAudio.decode(context, Uri.fromFile(encoded), decoded, 1);
            try (WavEdit wave = new WavEdit(decoded)) {
                assertEquals(rate, wave.rate);
                assertEquals(1, wave.channels);
                assertTrue(wave.frames > rate / 2L);
                short[] samples = LocalAudio.read(wave, wave.frames);
                int peak = 0;
                for (short sample : samples) peak = Math.max(peak, Math.abs((int) sample));
                assertTrue("AAC round-trip remains audible", peak > 1000);
            }
        } finally {
            encoded.delete(); decoded.delete();
        }
    }
}
