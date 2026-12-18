# StemStudio

An Android audio workstation that processes music on your phone. No account, cloud processing, website redirects or internet permission.

## Offline tools

| Tool | What it does |
| --- | --- |
| Vocal Remover | Compare the instrumental and isolated vocal at the same playback position; save either mix. |
| Splitter | Separate vocals, drums, bass and other; mix with per-stem gain, mute and solo; export an individual WAV, WAV mix, or ZIP. The included synthetic demo clip needs no external file. |
| Pitcher | Set pitch (±12 semitones) and speed (0.50×–2.00×) independently; compare detected and estimated output key and BPM. |
| Key & BPM | Estimate key, scale and tempo from the first 30 seconds of up to 10 selected tracks. |
| Cutter | Pick a waveform range or enter precise times, keep or remove that range, and set separate fades. |
| Joiner | Reorder and combine up to ten tracks; match them to the first track’s sample rate and channel count. |
| Recorder | Record a mono or stereo take, trim, preview, adjust EQ and reverb, and export. Mono is used when stereo capture is unavailable. |
| Karaoke | Record against a backing track and adjust voice pitch, EQ, reverb, levels and sync offset before exporting the mix. |
| Tap Tempo | Tap four or more beats to estimate BPM. |

No sign-in, server, browser redirect, or internet permission is used for these tools. Editing and recording output WAV or Android AAC-LC (M4A); AAC availability depends on the device encoder and sample rate. Stem exports use WAV or ZIP. MP3, WAV, M4A/AAC, FLAC, Ogg and Opus input depend on Android's available decoders. Splitter supports approximately two minutes on low-memory phones and up to five minutes on other devices. Recorder supports up to three minutes. Identical input can reuse the last successful split. No local timing or separation-quality parity with an online server is assumed.

## Build

Use JDK 17, Android SDK platform 34, NDK 26.1.10909125, and CMake 3.22.1. These are build-time downloads only; the installed app works offline.

```sh
bash tools/unpack-native.sh
bash tools/fetch-model.sh
./gradlew testDebugUnitTest assembleDebug
```

The test APK is `app/build/outputs/apk/debug/app-debug.apk`. [Android Actions](https://github.com/jhaa2k/stemstudio/actions/workflows/android.yml) builds and verifies the preview. Use an owner-managed release keystore for updates distributed to the public; the debug APK is not a production release. [Android 11 runtime checks](https://github.com/jhaa2k/stemstudio/actions/workflows/device-test.yml) use an x86_64 test build to exercise the app’s offline demo and AAC round-trip. The distributable preview stays ARM64.

Native foundations adapted from [sevagh/demucs-android](https://github.com/sevagh/demucs-android/tree/ce10ea5f1a177cdd2086e0ba13a5ab2cae0a4b44), [Demucs](https://github.com/facebookresearch/demucs) and [demucs.cpp](https://github.com/sevagh/demucs.cpp). The Android project is GPL-3.0; extracted third-party components include their own notices.
