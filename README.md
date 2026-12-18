# StemStudio

An Android audio workstation that processes music on your phone. No account, cloud processing, website redirects or internet permission.

| Tool | What it does |
| --- | --- |
| Vocal Remover | Separate a mix into a vocal-only or instrumental version. |
| 4-track Splitter | Extract vocals, drums, bass and other; adjust levels, mute or solo; export a WAV mix, stems or a ZIP. |
| Pitch & Speed | Change pitch by up to an octave and speed from 0.50× to 2.00× independently. |
| Key & BPM | Estimate the key and tempo from the first 30 seconds. |
| Audio Cutter | Trim by exact start/end time and optionally fade both edges. |
| Audio Joiner | Reorder and combine up to ten tracks; normalize them to the first track’s sample rate and channel count. |
| Voice Recorder | Record a local take, preview it and save a WAV. |
| Karaoke | Record against a backing track; adjust backing/voice levels and timing offset, then save a WAV mix. |
| Tap Tempo | Tap four or more beats to estimate BPM. |

Android 8+ on ARM64. The splitter uses a bundled Demucs model; a new song is CPU-intensive, and the last successful split is reused for identical input. Android's built-in decoders handle most common local audio formats in the editing tools; codec support varies by phone. Editing and recording produce PCM WAV. Splitter input is limited to five minutes, recording to three minutes, and edits are also size-limited to reduce memory pressure. For Karaoke, use headphones and adjust voice timing after recording if needed.

## Build

Use JDK 17, Android SDK platform 34, NDK 26.1.10909125, and CMake 3.22.1. These are build-time downloads only; the installed app works offline.

```sh
bash tools/unpack-native.sh
bash tools/fetch-model.sh
./gradlew testDebugUnitTest assembleDebug
```

The test APK is `app/build/outputs/apk/debug/app-debug.apk`. [Android Actions](https://github.com/jhaa2k/stemstudio/actions/workflows/android.yml) builds and verifies the preview. Use an owner-managed release keystore for updates distributed to the public; the debug APK is not a production release.

Native foundations adapted from [sevagh/demucs-android](https://github.com/sevagh/demucs-android/tree/ce10ea5f1a177cdd2086e0ba13a5ab2cae0a4b44), [Demucs](https://github.com/facebookresearch/demucs) and [demucs.cpp](https://github.com/sevagh/demucs.cpp). The Android project is GPL-3.0; extracted third-party components include their own notices.
