# Android specification coverage

This distinguishes preview implementation from further work. It is not a release certification.

| Requested items | Flutter Android preview | Not implemented / validation still needed |
| --- | --- | --- |
| 1–4, 6–10 | Four bundled offline Demucs stems, one synchronized PCM audio stream, editable mixer, instrument/vocal presets, individual/mixed/ZIP exports | No container with embedded independent editable tracks; the ZIP/DAW exports preserve individual files |
| 5, 30, 42, 46, 68 | Bundled native Demucs with a checksum-pinned model, no network permission | Spleeter, MDX-Net, imported model packs, optional cloud inference, TFLite/ONNX inference |
| 11–12, 18–20 | Local BPM/key estimates; normalization, mono/stereo, optional noise gate, independent pitch and tempo in export and tools | A noise gate is not AI de-noising or stem artifact reconstruction. Time stretching and pitch shifts are not guaranteed lossless |
| 13–17 | Platform decoder for compatible audio; WAV, FLAC, M4A and AAC when available; in-session sequential batch queue; edit range and fades | MP3 320k and Ogg export, codec-by-codec tests on target phones |
| 21–24, 27–29 | Local Android document picker, share/open intents, MediaStore publishing, scoped read-only sharing provider, notification request and mic permission in recording tools | Dedicated MediaStore song browser; Google Drive is available as a share destination if installed, not an app login |
| 25–26, 31–32, 55 | Native foreground processing, visible progress, cancel, storage/RAM safeguards, saved completed runs | Durable pending queue, computation checkpointing, automatic recovery after process kill, Wi-Fi and battery-aware job scheduling |
| 33–35, 52–56 | Material 3, edge-to-edge layout, Material You option, Android 8 min, ARM64 APK, widget, quick tile, launcher shortcuts, Flutter/native channel | This preview targets API 36; no dynamic feature modules or R8; x86_64 is CI only |
| 36–43, 47, 51 | No ads, sign-in, watermark, fees, telemetry, upload, or daily quota; GPL-3.0 | The on-device worker has RAM/storage/input guardrails. Results are retained in private local history until removed or rotated out; no cloud backend |
| 44–45, 48–50 | Flutter and Dart, Riverpod controller, native Android audio/PCM pipeline, local Android history metadata | Not FFmpegKit, just_audio, audio_session, or a SQLite persistence layer; FFmpegKit was retired |
| 57–62 | ZIP stems, standalone and mixed audio, REAPER-compatible WAV project ZIP, user-selected Android share, estimated monophonic MIDI, private history | Full polyphonic MIDI transcription and Google Drive backup API |
| 63–67 | Native Flutter semantic controls, flexible scaling, real local audio preview, retry, local-only quality rating | Physical-phone TalkBack, performance, and contrast certification |
| 69–89 | Material 3 home, picker, progress/ETA, mixer, waveforms, mini-player, settings, dark/light/system, responsive layout, export sheets, Hindi core labels and first-run guidance | Dedicated 3-page onboarding, full translation, complete visual and foldable coverage require further work |
