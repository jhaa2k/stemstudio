import 'dart:async';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

const stemNames = ['vocals', 'bass', 'drums', 'other'];

class Song {
  const Song(this.uri, this.title);
  final String uri, title;
}

class SplitSnapshot {
  const SplitSnapshot({
    this.working = false,
    this.progress = 0,
    this.message = '',
    this.status = 'idle',
    this.session = '',
    this.title = '',
    this.frames = 0,
    this.position = 0,
    this.sampleRate = 44100,
    this.playing = false,
    this.revision = 0,
    this.bpm = 0,
    this.key = '',
  });
  factory SplitSnapshot.decode(Map<Object?, Object?> m) => SplitSnapshot(
    working: m['working'] == true,
    progress: _integer(m['progress'], 0).clamp(0, 100).toInt(),
    message: m['message']?.toString() ?? '',
    status: m['status']?.toString() ?? 'idle',
    session: m['session']?.toString() ?? '',
    title: m['title']?.toString() ?? '',
    frames: _integer(m['frames'], 0),
    position: _integer(m['position'], 0),
    sampleRate: _integer(m['sampleRate'], 44100).clamp(1, 192000).toInt(),
    revision: _integer(m['revision'], 0),
    playing: m['playing'] == true,
    bpm: _integer(m['bpm'], 0),
    key: m['key']?.toString() ?? '',
  );
  static int _integer(Object? value, int fallback) =>
      value is num && value.isFinite ? value.toInt() : fallback;
  final bool working, playing;
  final int progress, frames, position, revision, sampleRate, bpm;
  final String message, status, session, title, key;
  bool get ready => session.isNotEmpty && frames > 0;
  List<Object> get signature => [
    working,
    progress,
    message,
    status,
    session,
    title,
    frames,
    position,
    playing,
    revision,
    sampleRate,
    bpm,
    key,
  ];
}

class StudioController extends ChangeNotifier {
  static const _native = MethodChannel('stemstudio/native');
  SplitSnapshot split = const SplitSnapshot();
  final List<Song> queue = [];
  List<Song> history = const [];
  List<String> formats = const ['wav', 'm4a'];
  int? exportProgress;
  int? etaSeconds;
  final _clock = Stopwatch();
  String pendingLaunch = '';
  int? maxDuration;
  int? maxInputBytes;
  bool? engineAvailable;
  String notice = '';
  bool _handlersReady = false;
  Song? lastAttempt;
  final gains = <double>[1, 1, 1, 1];
  final muted = <bool>[false, false, false, false];
  List<List<double>> waves = const [];
  String error = '';
  String activeTitle = '';
  int? solo;
  String preset = 'full';
  bool action = false, loop = false, batch = false;
  bool _waitingBatch = false;
  double master = 1;
  bool _closed = false, _polling = false, _sawPlaying = false;
  String _waveKey = '';
  Timer? _timer;
  Timer? _gainsTimer;

  void start() {
    if (!_handlersReady) {
      _handlersReady = true;
      _native.setMethodCallHandler((call) async {
        if (_closed) return;
        if (call.method == 'sharedAudioAvailable') await shared();
        if (call.method == 'launchActionAvailable') await getLaunchAction();
        if (call.method == 'exportProgress' && call.arguments is num) {
          exportProgress = (call.arguments as num)
              .toInt()
              .clamp(0, 100)
              .toInt();
          emit();
        }
      });
      unawaited(capabilities());
      unawaited(getLaunchAction());
    }
    // Polling works while the native job is active; platform is the single
    // source of truth for playback position and actual separation progress.
    _timer ??= Timer.periodic(
      const Duration(milliseconds: 230),
      (_) => refresh(),
    );
    unawaited(refresh());
  }

  void suspend() {
    _timer?.cancel();
    _timer = null;
    _sawPlaying = false;
  }

  void emit() {
    if (!_closed) notifyListeners();
  }

  Future<Object?> _call(String name, [Map<String, Object?>? args]) =>
      _native.invokeMethod<Object?>(name, args);

  Future<void> refresh() async {
    if (_polling || _closed) return;
    _polling = true;
    try {
      final data = await _call('getState', {'includeWaveforms': false});
      if (_closed || data is! Map) return;
      final next = SplitSnapshot.decode(Map<Object?, Object?>.from(data));
      final changed = !listEquals(next.signature, split.signature);
      if (next.working && !_clock.isRunning) {
        _clock
          ..reset()
          ..start();
      }
      final elapsed = _clock.elapsed.inSeconds;
      final eta =
          next.working &&
              next.progress >= 18 &&
              next.progress < 100 &&
              elapsed >= 4
          ? (elapsed * (100 - next.progress) / next.progress).round()
          : null;
      final changedEta = eta != etaSeconds;
      etaSeconds = eta;
      if (!next.working) _clock.stop();
      final previousSession = split.session;
      split = next;
      if (changed || changedEta) emit();
      if (!next.working && next.status == 'done' && next.ready)
        activeTitle = '';
      final key = next.session + ':' + next.revision.toString();
      if (previousSession != next.session) {
        waves = const [];
        if (next.ready) await _applyMix();
      }
      if (next.ready &&
          key != _waveKey &&
          data['metadataStatus'] != 'loading') {
        _waveKey = key;
        // Older bridge versions may already expose the waveforms on getState.
        Object? waveData = data['waveforms'];
        if (waveData is! Map || waveData.isEmpty) {
          try {
            waveData = await _call('getWaveforms');
          } on MissingPluginException {
            waveData = null;
          }
        }
        if (!_closed && _waveKey == key && waveData is Map) {
          final map = (waveData['waveforms'] is Map)
              ? waveData['waveforms'] as Map
              : waveData;
          waves = stemNames
              .map((stem) {
                final channel = map[stem];
                if (channel is! List) return <double>[];
                return channel
                    .whereType<num>()
                    .map(
                      (n) => n.isFinite
                          ? n.toDouble().clamp(0, 1).toDouble()
                          : 0.0,
                    )
                    .toList(growable: false);
              })
              .toList(growable: false);
          emit();
        }
      }
      if (batch && _waitingBatch && !next.working && next.status != 'idle') {
        if (next.status == 'error' || next.status == 'cancelled') {
          batch = false;
          _waitingBatch = false;
          emit();
        } else if (next.status == 'done' && !action) {
          _waitingBatch = false;
          if (queue.isEmpty) {
            batch = false;
            notice = 'Batch complete';
            emit();
          } else {
            // Let the current poll release its lock before starting the next file.
            scheduleMicrotask(() {
              if (!_closed && batch && !action) unawaited(_submitBatch());
            });
          }
        }
      }
      if (next.playing) {
        _sawPlaying = true;
      } else if (_sawPlaying) {
        _sawPlaying = false;
        if (loop && next.ready && next.position >= next.frames) {
          await _call('seek', {'frame': 0});
          await _call('play');
        }
      }
    } on PlatformException catch (e) {
      final reason =
          e.message ?? 'The on-device audio engine could not respond.';
      if (error != reason && !_closed) {
        error = reason;
        emit();
      }
    } on MissingPluginException {
      if (error.isEmpty && !_closed) {
        error = 'Audio processing is available in the Android build.';
        emit();
      }
    } finally {
      _polling = false;
    }
  }

  Future<void> _run(Future<void> Function() f) async {
    if (action || _closed) return;
    action = true;
    error = '';
    emit();
    try {
      await f();
      await refresh();
    } on PlatformException catch (e) {
      error =
          e.message ?? 'The Android audio tool could not complete the action.';
    } on MissingPluginException {
      error = 'This action is unavailable in this build.';
    } catch (_) {
      error = 'Could not complete this action. Please try again.';
    } finally {
      action = false;
      emit();
    }
  }

  Future<void> pick() => _run(() async {
    final picked = await _call('pickAudio');
    if (picked is! Map || picked['uris'] is! List) return;
    _addPicked(picked);
  });

  void _addPicked(Object? picked) {
    if (picked is! Map || picked['uris'] is! List) return;
    for (final item in picked['uris'] as List) {
      if (item is! Map) continue;
      final uri = item['uri']?.toString() ?? '';
      if (uri.isEmpty || queue.any((entry) => entry.uri == uri)) continue;
      queue.add(Song(uri, item['title']?.toString() ?? 'Audio track'));
    }
    emit();
  }

  Future<void> capabilities() async {
    try {
      final result = await _call('getCapabilities');
      if (result is! Map || result['formats'] is! List || _closed) return;
      maxDuration = result['maxDurationSeconds'] is num
          ? (result['maxDurationSeconds'] as num).toInt()
          : null;
      maxInputBytes = result['maxInputBytes'] is num
          ? (result['maxInputBytes'] as num).toInt()
          : null;
      if (result['engineAvailable'] is bool)
        engineAvailable = result['engineAvailable'] as bool;
      final detected = (result['formats'] as List)
          .whereType<String>()
          .where(
            (value) =>
                ['wav', 'm4a', 'aac', 'flac', 'ogg', 'mp3'].contains(value),
          )
          .toSet()
          .toList();
      if (detected.isNotEmpty) formats = detected;
      emit();
    } on PlatformException {
      /* Default device formats. */
    } on MissingPluginException {
      /* Legacy build. */
    }
  }

  Future<void> getLaunchAction() async {
    try {
      final value = await _call('getLaunchAction');
      if (value is String && !_closed) {
        pendingLaunch = value;
        emit();
      }
    } on PlatformException {
      /* No shortcut to handle. */
    } on MissingPluginException {
      /* Legacy build. */
    }
  }

  Future<void> shared() async {
    try {
      _addPicked(await _call('getSharedAudio'));
    } on PlatformException {
      /* Files remain available through the document picker. */
    } on MissingPluginException {
      /* Legacy build. */
    }
  }

  Future<void> refreshHistory() async {
    try {
      final data = await _call('getHistory');
      if (data is! List || _closed) return;
      history = data
          .whereType<Map>()
          .where((row) => row['session'] is String)
          .map(
            (row) => Song(
              row['session'] as String,
              row['title']?.toString() ?? 'Separated song',
            ),
          )
          .toList(growable: false);
      emit();
    } on MissingPluginException {
      history = split.ready ? [Song(split.session, split.title)] : [];
      emit();
    } on PlatformException catch (e) {
      error = e.message ?? 'Could not open the local library.';
      emit();
    }
  }

  Future<void> openSession(Song song) => _run(() async {
    final result = await _call('openSession', {'session': song.uri});
    if (result != true)
      throw PlatformException(
        code: 'missing-session',
        message: 'That split is no longer available.',
      );
  });

  Future<void> removeSession(Song song) => _run(() async {
    final result = await _call('removeSession', {'session': song.uri});
    if (result != true)
      throw PlatformException(
        code: 'missing-session',
        message: 'Could not remove that split.',
      );
    await refreshHistory();
  });

  Future<void> _submitBatch() async {
    if (queue.isEmpty || _closed || action) return;
    _waitingBatch = true;
    await splitSong(queue.first);
    if (error.isNotEmpty) {
      batch = false;
      _waitingBatch = false;
      emit();
    }
  }

  Future<void> startBatch() async {
    if (action || split.working || queue.isEmpty) return;
    batch = true;
    emit();
    await _submitBatch();
  }

  void stopBatch() {
    batch = false;
    _waitingBatch = false;
    emit();
  }

  Future<void> splitSong(Song song) => _run(() async {
    lastAttempt = song;
    await _call('startSplit', {'uri': song.uri, 'title': song.title});
    activeTitle = song.title;
    queue.remove(song);
  });
  Future<void> demo() => _run(() async {
    lastAttempt = null;
    await _call('startDemo');
    activeTitle = 'StemStudio demo';
  });
  void remove(Song song) {
    queue.remove(song);
    emit();
  }

  Future<void> cancel() => _run(() async {
    stopBatch();
    await _call('cancelSplit');
  });

  List<double> get effective => List.generate(
    4,
    (i) => (muted[i] || (solo != null && solo != i)) ? 0 : gains[i] * master,
  );
  Future<void> _applyMix() async {
    if (!split.ready || _closed) return;
    await _call('setMix', {'gains': effective});
  }

  void _scheduleMix() {
    emit();
    _gainsTimer?.cancel();
    _gainsTimer = Timer(const Duration(milliseconds: 42), () async {
      try {
        await _applyMix();
      } on PlatformException catch (e) {
        if (!_closed) {
          error = e.message ?? 'Could not update the mix.';
          emit();
        }
      } on MissingPluginException {
        /* Non-Android preview. */
      }
    });
  }

  void setGain(int i, double v) {
    gains[i] = v;
    preset = 'custom';
    _scheduleMix();
  }

  void setMaster(double v) {
    master = v;
    _scheduleMix();
  }

  void toggleMute(int i) {
    muted[i] = !muted[i];
    preset = 'custom';
    _scheduleMix();
  }

  void toggleSolo(int i) {
    solo = solo == i ? null : i;
    preset = 'custom';
    _scheduleMix();
  }

  void choosePreset(String value) {
    preset = value;
    for (var i = 0; i < 4; i++) {
      muted[i] = value == 'instrumental' ? i == 0 : value == 'vocals' && i != 0;
      if (value == 'full') gains[i] = 1;
    }
    solo = null;
    _scheduleMix();
  }

  void toggleLoop() {
    loop = !loop;
    emit();
  }

  Future<void> transport() => _run(() async {
    if (split.playing) {
      _sawPlaying = false;
      await _call('pause');
    } else {
      await _applyMix();
      await _call('play');
    }
  });

  Future<void> seek(int frame) => _run(() async {
    await _call('seek', {'frame': frame.clamp(0, split.frames).toInt()});
  });
  Future<void> save(
    String kind, [
    String? stem,
    Map<String, Object?> options = const {},
  ]) => _run(() async {
    exportProgress = 0;
    emit();
    try {
      final result = await _call('save', {
        'kind': kind,
        if (stem != null) 'stem': stem,
        'gains': ['stem', 'zip', 'daw', 'midi'].contains(kind)
            ? [1.0, 1.0, 1.0, 1.0]
            : effective,
        ...options,
      });
      if (result is Map) {
        if (result['saved'] == true) notice = 'Export saved';
        if (result['shared'] == true) notice = 'Share sheet opened';
      }
    } finally {
      exportProgress = null;
      emit();
    }
  });
  Future<void> openTool(int index) => _run(() async {
    await _call('openTool', {'tool': index});
  });
  void dismissError() {
    error = '';
    emit();
  }

  @override
  void dispose() {
    _closed = true;
    suspend();
    _gainsTimer?.cancel();
    _native.setMethodCallHandler(null);
    unawaited(_call('pause').then<void>((_) {}, onError: (_) {}));
    super.dispose();
  }
}
