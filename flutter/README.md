# StemStudio Flutter for Android

Free, local-first music separation with a Flutter Material 3 workspace and the existing StemStudio native Demucs engine. No accounts, ads, watermarks, tracking, paid APIs, or Internet permission in the release manifest.

## What works

- Pick one or several Android audio documents and queue songs in the workspace. The picker exposes local Android documents, including Downloads; cloud-only documents may not be available. Share audio from another app or start from the built-in demo.
- Bundled Demucs four-stem model (vocals, bass, drums, other), native foreground processing and progress/cancel. Open-source engine; no audio is uploaded by the app.
- Sample-synchronized preview, seek, mute, solo, gain and vocal/instrumental shortcuts. One shared native audio stream keeps stems aligned.
- Private local result history (up to ten splits), re-open/delete, and local quality rating. Deleting a private split does not delete copies already exported to Music or sent to another app.
- Native Recorder, Karaoke, Pitcher, Cutter, Joiner, Key/BPM and Tap Tempo tools from the previous Android project. Process previews and exports shown by the UI are real native calls.
- WAV, FLAC, M4A and AAC exports, ZIP/DAW packaging with WAV stems, and pitch-estimated monophonic MIDI where applicable. Android codec support varies. ZIP/DAW/MIDI use the Android file picker; audio can be published in Music through scoped storage on Android 10+; share destinations are chosen by the user.
- Dark/light/System theme, optional system dynamic color, English/Hindi core UI, reduced motion and accessible standard Flutter controls. Quick Settings shortcut, launcher shortcuts and a home-screen widget open the editor.

## Deliberate limits

- **Preview:** ARM64 Android 8+, API 36 target in this build. The x86_64 variant is for CI only. No public store registration or F-Droid publication is implied.
- No commercial quotas or daily caps; the bundled inference engine protects the device with an approximately two-minute input ceiling on low-RAM phones and five minutes otherwise, plus source/decoded-size and storage guardrails. Long sessions, process-kill checkpoints, and automatic restart after reboot are not supported. Foreground service supports background completion while Android keeps it alive. Import requires a source grant from Android.
- Demucs is the only included AI model. No Spleeter/MDX/custom model import, cloud inference, cloud backup API, or unverified formats. Google Drive can be chosen as a share destination if the user already has it installed; the app does not sign into it.
- No claim of perfectly lossless pitch or time stretching. MIDI is a monophonic estimate, not full instrument transcription. DAW archive is not AAF.
- The retired FFmpegKit package is not linked. The build uses Android MediaCodec and bundled native DSP; it does not advertise MP3/Ogg export options the build cannot encode.
- Temporary input and PCM intermediates are removed at end of inference. Final stems remain private until the user deletes them or they are aged out; copies saved outside the app follow Android/provider rules.

## Build locally

Requirements: Flutter 3.38.5, Dart bundled with Flutter, JDK 17, Android platform 36 with build-tools 36.0.0, NDK 26.1.10909125, CMake 3.22.1. Linux/macOS terminal or WSL for the preparation script. Build downloads SDK dependencies and a SHA-256 checked model; installed builds separate offline.

```sh
bash tools/prepare-native.sh
flutter pub get
flutter analyze
flutter test test
ORG_GRADLE_PROJECT_stemPreview=true flutter build apk --release --target-platform android-arm64
```

Preview APK: `build/app/outputs/flutter-apk/app-release.apk`. It uses the test signer explicitly and a separate application ID `com.jhaa2k.stemstudio.flutter`, so it can be installed alongside previous StemStudio builds. A signed release intended for repeat updates needs your own kept-offline key and matching signer. Configure `android/key.properties` with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`, then build without `stemPreview`. Never commit the key file or keystore.

## Source and notices

GPL-3.0 source distribution. Native engine uses [Demucs](https://github.com/facebookresearch/demucs), [demucs.cpp](https://github.com/sevagh/demucs.cpp) and [demucs-android](https://github.com/sevagh/demucs-android/tree/ce10ea5f1a177cdd2086e0ba13a5ab2cae0a4b44). The vendor archive retains third-party notices for bundled libraries. Model download is pinned to the preceding native build and checked before packaging.
