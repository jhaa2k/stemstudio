import 'dart:async';
import 'dart:math' as math;
import 'package:dynamic_color/dynamic_color.dart';
import 'package:flutter/material.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'studio_controller.dart';

const _accent = Color(0xff905fff);
const _dark = Color(0xff11101a);
const _stemColors = [
  Color(0xfff58bbf),
  Color(0xff86b8ff),
  Color(0xffffb269),
  Color(0xff85dcb6),
];
const _stemLabels = ['Vocals', 'Bass', 'Drums', 'Other'];

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const StemStudio());
}

final _studioProvider = ChangeNotifierProvider<StudioController>(
  (ref) => StudioController(),
);

class StemStudio extends StatelessWidget {
  const StemStudio({super.key});
  @override
  Widget build(BuildContext context) =>
      const ProviderScope(child: _StudioShell());
}

class _StudioShell extends ConsumerStatefulWidget {
  const _StudioShell();
  @override
  ConsumerState<_StudioShell> createState() => _StemStudioState();
}

class _StemStudioState extends ConsumerState<_StudioShell>
    with WidgetsBindingObserver {
  late final StudioController studio;
  final _messenger = GlobalKey<ScaffoldMessengerState>();
  var theme = ThemeMode.dark;
  var language = 'en';
  var motion = true;
  var systemColors = false;
  var screen = 0;
  var hint = true;

  String t(String s) => language == 'hi' ? _hindi[s] ?? s : s;

  @override
  void initState() {
    super.initState();
    studio = ref.read(_studioProvider);
    WidgetsBinding.instance.addObserver(this);
    studio.addListener(_launchShortcut);
    studio.start();
    unawaited(studio.shared());
    unawaited(_restore());
  }

  void _launchShortcut() {
    final action = studio.pendingLaunch;
    if (!mounted) return;
    if (studio.notice.isNotEmpty) {
      final notice = studio.notice;
      studio.notice = '';
      final messenger = _messenger.currentState;
      if (messenger != null) {
        messenger.hideCurrentSnackBar();
        messenger.showSnackBar(SnackBar(content: Text(t(notice))));
      }
    }
    if (action.isEmpty) return;
    studio.pendingLaunch = '';
    if (action == 'recent') {
      setState(() => screen = 1);
      unawaited(studio.refreshHistory());
    } else if (action == 'split') {
      setState(() => screen = 0);
      if (!studio.split.working) unawaited(studio.pick());
    }
  }

  Future<void> _restore() async {
    try {
      final prefs = await SharedPreferences.getInstance();
      if (!mounted) return;
      setState(() {
        theme = ThemeMode.values.firstWhere(
          (item) => item.name == prefs.getString('theme'),
          orElse: () => ThemeMode.dark,
        );
        language = prefs.getString('language') == 'hi' ? 'hi' : 'en';
        motion = prefs.getBool('motion') ?? true;
        systemColors = prefs.getBool('systemColors') ?? false;
        hint = !(prefs.getBool('hint-dismissed') ?? false);
      });
    } catch (_) {
      /* Preferences should not prevent use of the editor. */
    }
  }

  Future<void> _preferences() async {
    try {
      final prefs = await SharedPreferences.getInstance();
      await prefs.setString('theme', theme.name);
      await prefs.setString('language', language);
      await prefs.setBool('motion', motion);
      await prefs.setBool('systemColors', systemColors);
      await prefs.setBool('hint-dismissed', !hint);
    } catch (_) {
      /* Settings are still applied for this launch. */
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      studio.start();
      unawaited(studio.shared());
    } else if (state == AppLifecycleState.paused ||
        state == AppLifecycleState.detached) {
      studio.suspend();
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    studio.removeListener(_launchShortcut);
    studio.suspend();
    super.dispose();
  }

  ThemeData _theme(Brightness brightness, ColorScheme? platformColors) {
    final dark = brightness == Brightness.dark;
    final palette = systemColors && platformColors != null
        ? platformColors
        : ColorScheme.fromSeed(
            seedColor: _accent,
            brightness: brightness,
          ).copyWith(surface: dark ? _dark : const Color(0xfffbf8ff));
    return ThemeData(
      useMaterial3: true,
      colorScheme: palette,
      scaffoldBackgroundColor: palette.surface,
      visualDensity: VisualDensity.standard,
      snackBarTheme: const SnackBarThemeData(
        behavior: SnackBarBehavior.floating,
      ),
      inputDecorationTheme: const InputDecorationTheme(
        border: OutlineInputBorder(),
      ),
      navigationBarTheme: const NavigationBarThemeData(
        height: 65,
        elevation: 0,
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final controller = ref.watch(_studioProvider.notifier);
    return DynamicColorBuilder(
      builder: (light, dark) => MaterialApp(
        title: 'StemStudio',
        debugShowCheckedModeBanner: false,
        scaffoldMessengerKey: _messenger,
        theme: _theme(Brightness.light, light),
        darkTheme: _theme(Brightness.dark, dark),
        themeMode: theme,
        builder: (context, child) {
          if (child == null) return const SizedBox.shrink();
          if (motion) return child;
          return MediaQuery(
            data: MediaQuery.of(context).copyWith(disableAnimations: true),
            child: child,
          );
        },
        home: ListenableBuilder(
          listenable: controller,
          builder: (context, _) => Scaffold(
            appBar: AppBar(
              title: const _Wordmark(),
              actions: [
                IconButton(
                  tooltip: t('Settings'),
                  icon: const Icon(Icons.tune_rounded),
                  onPressed: () => setState(() => screen = 2),
                ),
                const SizedBox(width: 8),
              ],
            ),
            body: SafeArea(
              top: false,
              bottom: false,
              child: Center(
                child: ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 820),
                  child: switch (screen) {
                    0 => _studioPage(context),
                    1 => _libraryPage(context),
                    2 => _settingsPage(context),
                    _ => _aboutPage(context),
                  },
                ),
              ),
            ),
            bottomNavigationBar: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                if (screen == 0 &&
                    controller.split.ready &&
                    !controller.split.working &&
                    !controller.batch)
                  _Transport(
                    studio: controller,
                    t: t,
                    export: () => _export(context),
                  ),
                NavigationBar(
                  selectedIndex: screen,
                  labelBehavior: MediaQuery.sizeOf(context).width < 340
                      ? NavigationDestinationLabelBehavior.onlyShowSelected
                      : NavigationDestinationLabelBehavior.alwaysShow,
                  onDestinationSelected: (index) {
                    setState(() => screen = index);
                    if (index == 1) unawaited(studio.refreshHistory());
                  },
                  destinations: [
                    NavigationDestination(
                      icon: const Icon(Icons.graphic_eq_outlined),
                      selectedIcon: const Icon(Icons.graphic_eq_rounded),
                      label: t('Studio'),
                    ),
                    NavigationDestination(
                      icon: const Icon(Icons.library_music_outlined),
                      selectedIcon: const Icon(Icons.library_music_rounded),
                      label: t('Library'),
                    ),
                    NavigationDestination(
                      icon: const Icon(Icons.settings_outlined),
                      selectedIcon: const Icon(Icons.settings_rounded),
                      label: t('Settings'),
                    ),
                    NavigationDestination(
                      icon: const Icon(Icons.info_outline),
                      selectedIcon: const Icon(Icons.info_rounded),
                      label: t('About'),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _studioPage(BuildContext context) {
    final state = studio.split;
    final working = state.working;
    final unsupported = studio.engineAvailable == false;
    final busy = studio.action || (studio.batch && !working);
    final palette = Theme.of(context).colorScheme;
    final previousFailure =
        !working && (state.status == 'error' || state.status == 'cancelled');
    return ListView(
      key: const PageStorageKey('studio'),
      padding: const EdgeInsets.fromLTRB(16, 12, 16, 24),
      children: [
        if (studio.exportProgress != null)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: _Panel(
              child: Padding(
                padding: const EdgeInsets.all(12),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      t('Preparing export') +
                          '  ·  ' +
                          studio.exportProgress.toString() +
                          '%',
                    ),
                    const SizedBox(height: 6),
                    LinearProgressIndicator(
                      value: studio.exportProgress! / 100,
                    ),
                  ],
                ),
              ),
            ),
          ),
        if (studio.error.isNotEmpty)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: MaterialBanner(
              backgroundColor: palette.errorContainer,
              content: Text(studio.error),
              leading: const Icon(Icons.error_outline_rounded),
              actions: [
                TextButton(
                  onPressed: studio.dismissError,
                  child: Text(t('Dismiss')),
                ),
              ],
            ),
          ),
        if (unsupported)
          Padding(
            padding: const EdgeInsets.only(bottom: 12),
            child: _Panel(
              child: ListTile(
                leading: const Icon(Icons.phone_android_outlined),
                title: Text(t('Separation requires the ARM64 build.')),
                subtitle: Text(
                  t('The audio editing tools below can still be opened.'),
                ),
              ),
            ),
          ),
        if (working)
          _Working(
            snapshot: state,
            activeTitle: studio.activeTitle,
            cancel: busy ? null : studio.cancel,
            t: t,
            batchLeft: studio.batch ? studio.queue.length : null,
            eta: studio.etaSeconds,
          )
        else ...[
          if (!state.ready)
            _Hero(
              t: t,
              pick: busy || unsupported ? null : studio.pick,
              demo: busy || unsupported ? null : studio.demo,
            ),
          if (state.ready) ...[
            _ResultHeader(
              title: state.title,
              t: t,
              pick: busy ? null : studio.pick,
            ),
            if (state.bpm > 0 || state.key.isNotEmpty)
              Wrap(
                spacing: 6,
                children: [
                  if (state.bpm > 0)
                    Chip(label: Text(state.bpm.toString() + ' BPM')),
                  if (state.key.isNotEmpty) Chip(label: Text(state.key)),
                ],
              ),
            const SizedBox(height: 12),
            _Mixer(studio: studio, t: t),
          ],
          if (previousFailure || (!state.ready && state.message.isNotEmpty))
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: _Panel(
                child: ListTile(
                  leading: Icon(
                    previousFailure ? Icons.info_outline : Icons.graphic_eq,
                  ),
                  title: Text(state.message),
                  trailing: previousFailure && studio.lastAttempt != null
                      ? TextButton(
                          onPressed: busy
                              ? null
                              : () =>
                                    _confirmSplit(context, studio.lastAttempt!),
                          child: Text(t('Retry')),
                        )
                      : null,
                ),
              ),
            ),
          if (studio.queue.isNotEmpty) ...[
            const SizedBox(height: 16),
            _section(context, t('Song queue'), t('Split one song at a time.')),
            if (studio.queue.length > 1)
              Align(
                alignment: Alignment.centerLeft,
                child: TextButton.icon(
                  onPressed: busy || studio.batch || unsupported
                      ? null
                      : studio.startBatch,
                  icon: const Icon(Icons.queue_music_rounded),
                  label: Text(t('Process all')),
                ),
              ),
            const SizedBox(height: 8),
            for (final song in studio.queue)
              Padding(
                padding: const EdgeInsets.only(bottom: 8),
                child: _Panel(
                  child: ListTile(
                    leading: const Icon(Icons.audiotrack_outlined),
                    title: Text(
                      song.title,
                      maxLines: 2,
                      overflow: TextOverflow.ellipsis,
                    ),
                    subtitle: Text(t('Ready to split')),
                    onTap: busy ? null : () => _confirmSplit(context, song),
                    trailing: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        IconButton(
                          tooltip: t('Split song'),
                          onPressed: busy
                              ? null
                              : () => _confirmSplit(context, song),
                          icon: const Icon(Icons.play_circle_outline),
                        ),
                        IconButton(
                          tooltip: t('Remove'),
                          onPressed: busy ? null : () => studio.remove(song),
                          icon: const Icon(Icons.close),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
          ],
          if (!state.ready && hint && studio.queue.isEmpty) ...[
            const SizedBox(height: 14),
            _Panel(
              child: ListTile(
                leading: Icon(Icons.lightbulb_outline, color: palette.primary),
                title: Text(t('Start with a demo')),
                subtitle: Text(
                  t(
                    'The built-in clip runs the same model without importing a file.',
                  ),
                ),
                trailing: IconButton(
                  tooltip: t('Dismiss'),
                  icon: const Icon(Icons.close),
                  onPressed: () {
                    setState(() => hint = false);
                    unawaited(_preferences());
                  },
                ),
              ),
            ),
          ],
          const SizedBox(height: 24),
          _section(
            context,
            t('More tools'),
            t('Record, edit, or analyze audio offline.'),
          ),
          const SizedBox(height: 10),
          LayoutBuilder(
            builder: (context, constraints) {
              final columns = constraints.maxWidth >= 550
                  ? 3
                  : constraints.maxWidth >= 345
                  ? 2
                  : 1;
              final width =
                  (constraints.maxWidth - (columns - 1) * 8) / columns;
              return Wrap(
                spacing: 8,
                runSpacing: 8,
                children: [
                  for (final tool in _tools)
                    SizedBox(
                      width: width,
                      child: _Panel(
                        child: ListTile(
                          contentPadding: const EdgeInsets.symmetric(
                            horizontal: 12,
                            vertical: 4,
                          ),
                          leading: Icon(tool.icon, color: palette.primary),
                          title: Text(
                            t(tool.title),
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                          ),
                          onTap: busy ? null : () => studio.openTool(tool.id),
                        ),
                      ),
                    ),
                ],
              );
            },
          ),
          const SizedBox(height: 18),
          Text(
            t(
              'Your audio stays on this device. No account, uploads, or website redirects.',
            ),
            textAlign: TextAlign.center,
            style: Theme.of(
              context,
            ).textTheme.bodySmall?.copyWith(color: palette.onSurfaceVariant),
          ),
        ],
      ],
    );
  }

  Future<void> _confirmSplit(BuildContext context, Song song) async {
    await studio.splitSong(song);
  }

  Widget _libraryPage(BuildContext context) {
    final state = studio.split;
    final list = studio.history;
    return ListView(
      key: const PageStorageKey('library'),
      padding: const EdgeInsets.fromLTRB(16, 17, 16, 24),
      children: [
        _section(context, t('Library'), t('Recent on-device splits.')),
        const SizedBox(height: 12),
        if (list.isNotEmpty)
          for (final song in list)
            Padding(
              padding: const EdgeInsets.only(bottom: 8),
              child: _Panel(
                child: ListTile(
                  leading: const Icon(Icons.album_outlined),
                  title: Text(
                    song.title,
                    maxLines: 2,
                    overflow: TextOverflow.ellipsis,
                  ),
                  subtitle: Text(
                    t('4 editable stems') +
                        (song.uri == state.session
                            ? '  ·  ' + _time(state.frames, state.sampleRate)
                            : ''),
                  ),
                  enabled: !studio.action && !state.working,
                  trailing: IconButton(
                    tooltip: t('Delete split'),
                    icon: const Icon(Icons.delete_outline),
                    onPressed: studio.action || state.working
                        ? null
                        : () => _delete(context, song),
                  ),
                  onTap: () async {
                    if (song.uri != state.session)
                      await studio.openSession(song);
                    if (mounted && studio.error.isEmpty)
                      setState(() => screen = 0);
                  },
                ),
              ),
            )
        else if (state.ready)
          _Panel(
            child: ListTile(
              leading: const Icon(Icons.album_outlined),
              title: Text(
                state.title.isEmpty ? t('Latest split') : state.title,
              ),
              subtitle: Text(
                t('4 editable stems') +
                    '  ·  ' +
                    _time(state.frames, state.sampleRate),
              ),
              trailing: const Icon(Icons.chevron_right),
              onTap: () => setState(() => screen = 0),
            ),
          )
        else
          _Panel(
            child: Padding(
              padding: const EdgeInsets.all(24),
              child: Column(
                children: [
                  const Icon(Icons.library_music_outlined, size: 44),
                  const SizedBox(height: 12),
                  Text(
                    t('No stems yet'),
                    style: Theme.of(context).textTheme.titleLarge,
                  ),
                  const SizedBox(height: 8),
                  Text(t('Split a song to see it here.')),
                  const SizedBox(height: 12),
                  FilledButton.tonal(
                    onPressed: () => setState(() => screen = 0),
                    child: Text(t('Open Studio')),
                  ),
                ],
              ),
            ),
          ),
        const SizedBox(height: 12),
        Text(
          t(
            'Recent mixes use app storage. Export important stems before adding more songs.',
          ),
        ),
      ],
    );
  }

  Future<void> _delete(BuildContext context, Song song) async {
    final confirm = await showDialog<bool>(
      context: context,
      builder: (context) => AlertDialog(
        title: Text(t('Delete split?')),
        content: Text(
          t(
            'This removes the cached stems, not your source song or exported files.',
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(context, false),
            child: Text(t('Cancel')),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(context, true),
            child: Text(t('Delete split')),
          ),
        ],
      ),
    );
    if (confirm == true) await studio.removeSession(song);
  }

  Widget _settingsPage(BuildContext context) => ListView(
    key: const PageStorageKey('settings'),
    padding: const EdgeInsets.fromLTRB(16, 17, 16, 24),
    children: [
      _section(context, t('Settings'), t('Make StemStudio yours.')),
      const SizedBox(height: 14),
      _Panel(
        child: Column(
          children: [
            ListTile(
              leading: const Icon(Icons.dark_mode_outlined),
              title: Text(t('Theme')),
              subtitle: Text(t('Match your phone or pick a style.')),
              trailing: DropdownButton<ThemeMode>(
                value: theme,
                underline: const SizedBox.shrink(),
                onChanged: (v) {
                  if (v != null) {
                    setState(() => theme = v);
                    unawaited(_preferences());
                  }
                },
                items: [
                  for (final entry in ThemeMode.values)
                    DropdownMenuItem(
                      value: entry,
                      child: Text(
                        t(switch (entry) {
                          ThemeMode.dark => 'Dark',
                          ThemeMode.light => 'Light',
                          _ => 'System',
                        }),
                      ),
                    ),
                ],
              ),
            ),
            ListTile(
              leading: const Icon(Icons.translate_rounded),
              title: Text(t('Language')),
              subtitle: Text(t('Studio interface')),
              trailing: DropdownButton<String>(
                value: language,
                underline: const SizedBox.shrink(),
                onChanged: (v) {
                  if (v != null) {
                    setState(() => language = v);
                    unawaited(_preferences());
                  }
                },
                items: const [
                  DropdownMenuItem(value: 'en', child: Text('English')),
                  DropdownMenuItem(value: 'hi', child: Text('हिन्दी')),
                ],
              ),
            ),
            SwitchListTile(
              secondary: const Icon(Icons.motion_photos_off_outlined),
              value: !motion,
              title: Text(t('Reduce motion')),
              onChanged: (v) {
                setState(() => motion = !v);
                unawaited(_preferences());
              },
            ),
            SwitchListTile(
              secondary: const Icon(Icons.color_lens_outlined),
              value: systemColors,
              title: Text(t('Use wallpaper colors')),
              subtitle: Text(
                t('Applies Android dynamic colors on supported devices.'),
              ),
              onChanged: (v) {
                setState(() => systemColors = v);
                unawaited(_preferences());
              },
            ),
          ],
        ),
      ),
      const SizedBox(height: 12),
      _Panel(
        child: Padding(
          padding: const EdgeInsets.all(16),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                t('Audio engine'),
                style: Theme.of(context).textTheme.titleMedium,
              ),
              const SizedBox(height: 6),
              const Text('Hybrid Transformer Demucs · 4 stems'),
              if (studio.maxDuration != null && studio.maxInputBytes != null)
                Text(
                  studio.maxDuration.toString() +
                      ' s · ' +
                      (studio.maxInputBytes! ~/ (1024 * 1024)).toString() +
                      ' MB',
                ),
              const SizedBox(height: 4),
              Text(
                t('Available export formats') +
                    ': ' +
                    studio.formats.map((s) => s.toUpperCase()).join(', '),
              ),
              const SizedBox(height: 6),
              Text(
                t(
                  'The bundled model uses your phone’s CPU. Longer songs take more time and memory.',
                ),
              ),
              const SizedBox(height: 6),
              Text(
                t(
                  'No uploads or analytics. Recent splits are kept in private app storage.',
                ),
              ),
            ],
          ),
        ),
      ),
    ],
  );

  Widget _aboutPage(BuildContext context) => ListView(
    padding: const EdgeInsets.fromLTRB(16, 15, 16, 24),
    children: [
      _section(
        context,
        'StemStudio',
        t('An offline audio workstation for Android.'),
      ),
      const SizedBox(height: 12),
      _Panel(
        child: Column(
          children: [
            ListTile(
              title: Text(t('Privacy')),
              leading: const Icon(Icons.shield_outlined),
              subtitle: Text(
                t(
                  'No uploads, analytics, or account. Audio stays on your device.',
                ),
              ),
            ),
            ListTile(
              title: Text(t('Open-source licenses')),
              leading: const Icon(Icons.code_rounded),
              onTap: () => showLicensePage(
                context: context,
                applicationName: 'StemStudio',
              ),
            ),
            ListTile(
              title: Text(t('Credits')),
              leading: const Icon(Icons.people_alt_outlined),
              subtitle: const Text('Demucs · demucs.cpp · Flutter'),
            ),
          ],
        ),
      ),
    ],
  );

  Future<void> _export(BuildContext context) async {
    await showModalBottomSheet<void>(
      context: context,
      showDragHandle: true,
      useSafeArea: true,
      isScrollControlled: true,
      builder: (sheet) => ListView(
        shrinkWrap: true,
        padding: const EdgeInsets.only(bottom: 18),
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(18, 0, 18, 8),
            child: _section(
              sheet,
              t('Export audio'),
              t('Save files to a folder on your device.'),
            ),
          ),
          ListTile(
            leading: const Icon(Icons.queue_music_rounded),
            title: Text(t('Current mix')),
            subtitle: Text(t('WAV · includes current gains, mute and solo')),
            onTap: () {
              Navigator.pop(sheet);
              unawaited(studio.save('mix'));
            },
          ),
          ListTile(
            leading: const Icon(Icons.folder_zip_outlined),
            title: Text(t('All four stems')),
            subtitle: Text(t('ZIP · original individual WAV tracks')),
            onTap: () {
              Navigator.pop(sheet);
              unawaited(studio.save('zip'));
            },
          ),
          ListTile(
            leading: const Icon(Icons.piano_outlined),
            title: Text(t('MIDI melody estimate')),
            subtitle: Text(
              t('Choose one isolated stem. Best with a clear bassline.'),
            ),
            onTap: () {
              Navigator.pop(sheet);
              unawaited(_midi(context));
            },
          ),
          ListTile(
            leading: const Icon(Icons.multitrack_audio_outlined),
            title: Text(t('REAPER project')),
            subtitle: Text(
              t('ZIP · editable REAPER project, WAV tracks, XML manifest'),
            ),
            onTap: () {
              Navigator.pop(sheet);
              unawaited(studio.save('daw'));
            },
          ),
          ListTile(
            leading: const Icon(Icons.settings_suggest_outlined),
            title: Text(t('Advanced export')),
            subtitle: Text(t('Range, fades, format and mix processing')),
            onTap: () {
              Navigator.pop(sheet);
              unawaited(_advanced(context));
            },
          ),
          for (var i = 0; i < 4; i++)
            ListTile(
              leading: Icon(Icons.audiotrack, color: _stemInk(sheet, i)),
              title: Text(t(_stemLabels[i]) + ' · WAV'),
              onTap: () {
                Navigator.pop(sheet);
                unawaited(studio.save('stem', stemNames[i]));
              },
            ),
        ],
      ),
    );
  }

  Future<void> _midi(BuildContext context) async {
    final stem = await showModalBottomSheet<String>(
      context: context,
      useSafeArea: true,
      showDragHandle: true,
      builder: (sheet) => Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 0, 16, 8),
            child: _section(
              sheet,
              t('MIDI melody estimate'),
              t('Monophonic estimate. Drum parts are not transcribed.'),
            ),
          ),
          for (final i in [1, 0, 3])
            ListTile(
              leading: Icon(
                Icons.audiotrack_rounded,
                color: _stemInk(sheet, i),
              ),
              title: Text(t(_stemLabels[i])),
              onTap: () => Navigator.pop(sheet, stemNames[i]),
            ),
        ],
      ),
    );
    if (stem != null) await studio.save('midi', stem);
  }

  Future<void> _advanced(BuildContext context) async {
    final options = await showModalBottomSheet<Map<String, Object?>>(
      context: context,
      useSafeArea: true,
      isScrollControlled: true,
      showDragHandle: true,
      builder: (context) => _ExportOptions(studio: studio, t: t),
    );
    if (options != null) await studio.save('mix', null, options);
  }
}

Widget _section(BuildContext context, String title, String description) =>
    Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(
          title,
          style: Theme.of(
            context,
          ).textTheme.titleLarge?.copyWith(fontWeight: FontWeight.w700),
        ),
        const SizedBox(height: 3),
        Text(
          description,
          style: TextStyle(
            color: Theme.of(context).colorScheme.onSurfaceVariant,
          ),
        ),
      ],
    );

Color _stemInk(BuildContext context, int i) =>
    Theme.of(context).brightness == Brightness.dark
    ? _stemColors[i]
    : Color.lerp(_stemColors[i], const Color(0xff160b2c), .55)!;

class _Panel extends StatelessWidget {
  const _Panel({required this.child});
  final Widget child;
  @override
  Widget build(BuildContext context) {
    final p = Theme.of(context).colorScheme;
    return Material(
      color: p.surfaceContainerLow,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(19),
        side: BorderSide(color: p.outlineVariant.withAlpha(94)),
      ),
      clipBehavior: Clip.antiAlias,
      child: child,
    );
  }
}

class _Wordmark extends StatelessWidget {
  const _Wordmark();
  @override
  Widget build(BuildContext context) => Row(
    mainAxisSize: MainAxisSize.min,
    children: [
      Container(
        width: 33,
        height: 33,
        decoration: BoxDecoration(
          borderRadius: BorderRadius.circular(10),
          gradient: const LinearGradient(
            colors: [Color(0xff8850f5), Color(0xff445ae4)],
          ),
        ),
        child: const Icon(Icons.graphic_eq, color: Colors.white, size: 20),
      ),
      const SizedBox(width: 9),
      const Flexible(
        child: Text(
          'StemStudio',
          maxLines: 1,
          overflow: TextOverflow.ellipsis,
          style: TextStyle(fontWeight: FontWeight.w800),
        ),
      ),
    ],
  );
}

class _Hero extends StatelessWidget {
  const _Hero({required this.t, required this.pick, required this.demo});
  final String Function(String) t;
  final VoidCallback? pick, demo;
  @override
  Widget build(BuildContext context) {
    final p = Theme.of(context).colorScheme;
    return _Panel(
      child: Padding(
        padding: const EdgeInsets.fromLTRB(18, 19, 18, 18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
              decoration: BoxDecoration(
                color: p.secondaryContainer,
                borderRadius: BorderRadius.circular(16),
              ),
              child: Text(
                t('OFFLINE AI STUDIO'),
                style: TextStyle(
                  color: p.onSecondaryContainer,
                  fontWeight: FontWeight.w800,
                  letterSpacing: .7,
                  fontSize: 11,
                ),
              ),
            ),
            const SizedBox(height: 12),
            Text(
              t('Split music into separated parts with AI'),
              style: Theme.of(context).textTheme.headlineMedium?.copyWith(
                fontWeight: FontWeight.w800,
                height: 1.08,
              ),
            ),
            const SizedBox(height: 8),
            Text(
              t(
                'Isolate vocals, bass, drums, and other instruments. Mix and save them offline.',
              ),
              style: TextStyle(color: p.onSurfaceVariant, height: 1.4),
            ),
            const SizedBox(height: 14),
            SizedBox(
              height: 50,
              width: double.infinity,
              child: CustomPaint(
                painter: _Signal(
                  p.primary,
                  List.generate(
                    70,
                    (i) =>
                        (.28 + .72 * math.sin(i * math.pi / 69)) *
                        (.30 + .70 * math.sin(i * 1.23).abs()),
                  ),
                ),
              ),
            ),
            const SizedBox(height: 13),
            SizedBox(
              width: double.infinity,
              child: FilledButton.icon(
                onPressed: pick,
                icon: const Icon(Icons.library_music_outlined),
                label: Text(t('Choose audio files')),
                style: FilledButton.styleFrom(
                  minimumSize: const Size.fromHeight(52),
                ),
              ),
            ),
            SizedBox(
              width: double.infinity,
              child: TextButton.icon(
                onPressed: demo,
                icon: const Icon(Icons.science_outlined),
                label: Text(t('Try a demo clip')),
              ),
            ),
            Center(
              child: Text(
                'MP3 · WAV · FLAC · OGG · M4A · AAC',
                style: Theme.of(
                  context,
                ).textTheme.labelSmall?.copyWith(color: p.onSurfaceVariant),
              ),
            ),
          ],
        ),
      ),
    );
  }
}

class _ResultHeader extends StatelessWidget {
  const _ResultHeader({
    required this.title,
    required this.t,
    required this.pick,
  });
  final String title;
  final String Function(String) t;
  final VoidCallback? pick;
  @override
  Widget build(BuildContext context) => Row(
    children: [
      Expanded(
        child: _section(
          context,
          title.isEmpty ? t('Track mixer') : title,
          t('Four separated tracks'),
        ),
      ),
      const SizedBox(width: 7),
      IconButton.filledTonal(
        tooltip: t('Choose audio files'),
        onPressed: pick,
        icon: const Icon(Icons.add_rounded),
      ),
    ],
  );
}

class _Working extends StatelessWidget {
  const _Working({
    required this.snapshot,
    required this.activeTitle,
    required this.cancel,
    required this.t,
    this.batchLeft,
    this.eta,
  });
  final SplitSnapshot snapshot;
  final String activeTitle;
  final VoidCallback? cancel;
  final int? batchLeft, eta;
  final String Function(String) t;
  @override
  Widget build(BuildContext context) => _Panel(
    child: Padding(
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Icon(Icons.multitrack_audio_rounded, size: 38),
          const SizedBox(height: 14),
          Text(
            t('Separating tracks'),
            style: Theme.of(context).textTheme.headlineSmall,
          ),
          if (activeTitle.isNotEmpty) Text(activeTitle),
          if (batchLeft != null)
            Text(t('Queued after this track') + ': ' + batchLeft.toString()),
          const SizedBox(height: 15),
          Semantics(
            liveRegion: true,
            child: Row(
              children: [
                Expanded(
                  child: Text(
                    snapshot.message.isEmpty
                        ? t('Processing on this device…')
                        : snapshot.message,
                  ),
                ),
                Text(snapshot.progress.toString() + '%'),
              ],
            ),
          ),
          const SizedBox(height: 8),
          LinearProgressIndicator(
            value: snapshot.progress / 100,
            borderRadius: BorderRadius.circular(9),
            minHeight: 7,
          ),
          if (eta != null)
            Padding(
              padding: const EdgeInsets.only(top: 8),
              child: Text(t('Estimated time left') + '  ~' + _time(eta!, 1)),
            ),
          const SizedBox(height: 13),
          Text(
            t(
              'Keep this screen open for preview. New songs can take several minutes on older phones.',
            ),
          ),
          const SizedBox(height: 12),
          OutlinedButton.icon(
            onPressed: cancel,
            icon: const Icon(Icons.close_rounded),
            label: Text(t('Cancel')),
          ),
        ],
      ),
    ),
  );
}

class _Mixer extends StatelessWidget {
  const _Mixer({required this.studio, required this.t});
  final StudioController studio;
  final String Function(String) t;
  @override
  Widget build(BuildContext context) {
    final p = Theme.of(context).colorScheme;
    final state = studio.split;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 6,
          runSpacing: 4,
          children: [
            for (final pair in [
              ('full', 'Reset mix'),
              ('instrumental', 'Instrumental'),
              ('vocals', 'Acapella'),
            ])
              ChoiceChip(
                label: Text(t(pair.$2)),
                selected: studio.preset == pair.$1,
                onSelected: (_) => studio.choosePreset(pair.$1),
              ),
          ],
        ),
        const SizedBox(height: 9),
        for (var i = 0; i < 4; i++)
          Padding(
            padding: const EdgeInsets.only(bottom: 8),
            child: _Panel(
              child: Padding(
                padding: const EdgeInsets.fromLTRB(12, 7, 12, 3),
                child: Column(
                  children: [
                    Row(
                      children: [
                        Icon(
                          Icons.circle,
                          size: 9,
                          color: _stemInk(context, i),
                        ),
                        const SizedBox(width: 7),
                        Expanded(
                          child: Text(
                            t(_stemLabels[i]),
                            style: Theme.of(context).textTheme.titleMedium
                                ?.copyWith(fontWeight: FontWeight.w700),
                          ),
                        ),
                        IconButton(
                          tooltip: t('Solo') + ' ' + t(_stemLabels[i]),
                          isSelected: studio.solo == i,
                          onPressed: () => studio.toggleSolo(i),
                          icon: const Icon(Icons.headphones_outlined, size: 20),
                          selectedIcon: Icon(
                            Icons.headphones,
                            color: p.primary,
                            size: 20,
                          ),
                        ),
                        IconButton(
                          tooltip: t('Mute') + ' ' + t(_stemLabels[i]),
                          isSelected: studio.muted[i],
                          onPressed: () => studio.toggleMute(i),
                          icon: const Icon(Icons.volume_up_outlined, size: 19),
                          selectedIcon: Icon(
                            Icons.volume_off_outlined,
                            color: p.error,
                            size: 19,
                          ),
                        ),
                        IconButton(
                          tooltip: t('Save WAV') + ' · ' + t(_stemLabels[i]),
                          onPressed: studio.action
                              ? null
                              : () => studio.save('stem', stemNames[i]),
                          icon: const Icon(Icons.download_outlined, size: 20),
                        ),
                      ],
                    ),
                    Semantics(
                      label: t(_stemLabels[i]) + ' ' + t('waveform'),
                      child: Opacity(
                        opacity: studio.effective[i] == 0 ? .4 : 1,
                        child: SizedBox(
                          width: double.infinity,
                          height: 23,
                          child: CustomPaint(
                            painter: _Signal(
                              _stemInk(context, i),
                              studio.waves.length > i
                                  ? studio.waves[i]
                                  : const [],
                              fraction: state.frames > 0
                                  ? state.position / state.frames
                                  : 0,
                            ),
                          ),
                        ),
                      ),
                    ),
                    Row(
                      children: [
                        Expanded(
                          child: Semantics(
                            label: t(_stemLabels[i]) + ' ' + t('volume'),
                            child: Slider(
                              value: studio.gains[i],
                              min: 0,
                              max: 1.5,
                              divisions: 150,
                              activeColor: _stemInk(context, i),
                              label:
                                  (studio.gains[i] * 100).round().toString() +
                                  '%',
                              semanticFormatterCallback: (v) =>
                                  (v * 100).round().toString() + '%',
                              onChanged: (v) => studio.setGain(i, v),
                            ),
                          ),
                        ),
                        SizedBox(
                          width: 43,
                          child: Text(
                            (studio.gains[i] * 100).round().toString() + '%',
                            textAlign: TextAlign.end,
                            style: Theme.of(context).textTheme.labelMedium,
                          ),
                        ),
                      ],
                    ),
                  ],
                ),
              ),
            ),
          ),
      ],
    );
  }
}

class _Transport extends StatefulWidget {
  const _Transport({
    required this.studio,
    required this.t,
    required this.export,
  });
  final StudioController studio;
  final String Function(String) t;
  final VoidCallback export;
  @override
  State<_Transport> createState() => _TransportState();
}

class _TransportState extends State<_Transport> {
  double? _drag;
  @override
  Widget build(BuildContext context) {
    final controller = widget.studio;
    final state = controller.split;
    final p = Theme.of(context).colorScheme;
    final pos = (_drag ?? state.position.toDouble())
        .clamp(0, state.frames)
        .toDouble();
    return Material(
      color: p.surfaceContainer,
      child: Padding(
        padding: const EdgeInsets.fromLTRB(12, 2, 12, 3),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Row(
              children: [
                Text(
                  _time(pos.toInt(), state.sampleRate),
                  style: Theme.of(context).textTheme.labelSmall,
                ),
                Expanded(
                  child: Semantics(
                    label: widget.t('Playback position'),
                    child: Slider(
                      value: pos,
                      min: 0,
                      max: math.max(1, state.frames).toDouble(),
                      semanticFormatterCallback: (v) =>
                          _time(v.toInt(), state.sampleRate),
                      onChangeStart: (v) => setState(() => _drag = v),
                      onChanged: (v) => setState(() => _drag = v),
                      onChangeEnd: (v) {
                        setState(() => _drag = null);
                        unawaited(controller.seek(v.round()));
                      },
                    ),
                  ),
                ),
                Text(
                  _time(state.frames, state.sampleRate),
                  style: Theme.of(context).textTheme.labelSmall,
                ),
              ],
            ),
            Row(
              children: [
                IconButton.filled(
                  tooltip: widget.t(state.playing ? 'Pause' : 'Play'),
                  onPressed: controller.action ? null : controller.transport,
                  icon: Icon(
                    state.playing
                        ? Icons.pause_rounded
                        : Icons.play_arrow_rounded,
                  ),
                ),
                IconButton(
                  tooltip: widget.t('Loop'),
                  isSelected: controller.loop,
                  onPressed: controller.toggleLoop,
                  icon: const Icon(Icons.repeat_rounded),
                  selectedIcon: Icon(
                    Icons.repeat_one_rounded,
                    color: p.primary,
                  ),
                ),
                IconButton(
                  tooltip: widget.t('Master volume'),
                  onPressed: () => _master(context),
                  icon: const Icon(Icons.volume_up_outlined),
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Align(
                    alignment: Alignment.centerRight,
                    child: FilledButton.tonalIcon(
                      onPressed: controller.action ? null : widget.export,
                      icon: const Icon(Icons.ios_share_rounded, size: 18),
                      label: Text(
                        widget.t('Export'),
                        overflow: TextOverflow.ellipsis,
                      ),
                    ),
                  ),
                ),
              ],
            ),
          ],
        ),
      ),
    );
  }

  void _master(BuildContext context) => showModalBottomSheet<void>(
    context: context,
    showDragHandle: true,
    useSafeArea: true,
    builder: (context) => ListenableBuilder(
      listenable: widget.studio,
      builder: (context, child) => Padding(
        padding: const EdgeInsets.fromLTRB(17, 0, 17, 20),
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(
              widget.t('Master volume'),
              style: Theme.of(context).textTheme.titleLarge,
            ),
            Semantics(
              label: widget.t('Master volume'),
              child: Slider(
                min: 0,
                max: 1,
                divisions: 100,
                value: widget.studio.master,
                label: (widget.studio.master * 100).round().toString() + '%',
                onChanged: widget.studio.setMaster,
              ),
            ),
          ],
        ),
      ),
    ),
  );
}

class _Signal extends CustomPainter {
  const _Signal(this.color, this.samples, {this.fraction});
  final Color color;
  final List<double> samples;
  final double? fraction;

  @override
  void paint(Canvas canvas, Size size) {
    if (samples.isEmpty) {
      final faint = Paint()
        ..color = color.withAlpha(64)
        ..strokeWidth = 1;
      canvas.drawLine(
        Offset(0, size.height / 2),
        Offset(size.width, size.height / 2),
        faint,
      );
      return;
    }
    final paint = Paint()..strokeCap = StrokeCap.round;
    final step = size.width / samples.length;
    paint.strokeWidth = (step * .55).clamp(.8, 3).toDouble();
    for (var i = 0; i < samples.length; i++) {
      final x = (i + .5) * step;
      final h = math.max(1.1, samples[i] * (size.height - 2) / 2);
      paint.color = fraction == null || i / samples.length <= fraction!
          ? color
          : color.withAlpha(92);
      canvas.drawLine(
        Offset(x, size.height / 2 - h),
        Offset(x, size.height / 2 + h),
        paint,
      );
    }
  }

  @override
  bool shouldRepaint(covariant _Signal old) =>
      old.color != color || old.samples != samples || old.fraction != fraction;
}

String _time(int frame, int rate) {
  final total = frame ~/ math.max(1, rate);
  return (total ~/ 60).toString() +
      ':' +
      (total % 60).toString().padLeft(2, '0');
}

const _tools = [
  (id: 0, title: 'Vocal Remover', icon: Icons.record_voice_over_outlined),
  (id: 2, title: 'Pitcher', icon: Icons.speed_rounded),
  (id: 3, title: 'Key & BPM', icon: Icons.piano_outlined),
  (id: 4, title: 'Cutter', icon: Icons.content_cut_rounded),
  (id: 5, title: 'Joiner', icon: Icons.call_merge_rounded),
  (id: 6, title: 'Recorder', icon: Icons.mic_none_rounded),
  (id: 7, title: 'Karaoke', icon: Icons.lyrics_outlined),
  (id: 8, title: 'Tap Tempo', icon: Icons.touch_app_outlined),
];

const _hindi = <String, String>{
  'Studio': 'स्टूडियो',
  'Library': 'लाइब्रेरी',
  'Settings': 'सेटिंग्स',
  'No stems yet': 'अभी कोई ट्रैक नहीं',
  'Your latest on-device split.': 'डिवाइस पर आपका पिछला स्प्लिट।',
  'Open Studio': 'स्टूडियो खोलें',
  'OFFLINE AI STUDIO': 'ऑफ़लाइन AI स्टूडियो',
  'Split music into separated parts with AI': 'AI से संगीत के ट्रैक अलग करें',
  'Isolate vocals, bass, drums, and other instruments. Mix and save them offline.':
      'वोकल, बास, ड्रम और दूसरे वाद्य अलग करें। ऑफ़लाइन मिक्स करें और सेव करें।',
  'Choose audio files': 'ऑडियो फ़ाइलें चुनें',
  'Try a demo clip': 'डेमो क्लिप चलाएँ',
  'Start with a demo': 'डेमो से शुरू करें',
  'The built-in clip runs the same model without importing a file.':
      'बिना फ़ाइल लिए डेमो उसी AI मॉडल पर चलता है।',
  'Dismiss': 'बंद करें',
  'Song queue': 'गानों की कतार',
  'Split one song at a time.': 'एक बार में एक गाना बाँटें।',
  'Ready to split': 'स्प्लिट के लिए तैयार',
  'Split song': 'गाना बाँटें',
  'Remove': 'हटाएँ',
  'More tools': 'और टूल',
  'Record, edit, or analyze audio offline.':
      'ऑडियो रिकॉर्ड, एडिट या विश्लेषण करें।',
  'Cancel': 'रद्द करें',
  'Track mixer': 'ट्रैक मिक्सर',
  'Four separated tracks': 'चार अलग ट्रैक',
  'Vocals': 'वोकल',
  'Bass': 'बास',
  'Drums': 'ड्रम',
  'Other': 'अन्य',
  'Reset mix': 'मिक्स रीसेट',
  'Instrumental': 'इंस्ट्रूमेंटल',
  'Acapella': 'एकापेला',
  'Solo': 'सोलो',
  'Mute': 'म्यूट',
  'Pause': 'रोकें',
  'Play': 'चलाएँ',
  'Loop': 'लूप',
  'Master volume': 'मास्टर वॉल्यूम',
  'Export': 'एक्सपोर्ट',
  'Export audio': 'ऑडियो एक्सपोर्ट',
  'Current mix': 'मौजूदा मिक्स',
  'All four stems': 'चारों ट्रैक',
  'Save WAV': 'WAV सेव करें',
  'Theme': 'थीम',
  'Dark': 'डार्क',
  'Light': 'लाइट',
  'System': 'सिस्टम',
  'Language': 'भाषा',
  'About': 'ऐप के बारे में',
  'Use wallpaper colors': 'वॉलपेपर के रंग इस्तेमाल करें',
  'Privacy': 'गोपनीयता',
  'Open-source licenses': 'ओपन सोर्स लाइसेंस',
  'Reduce motion': 'एनिमेशन कम करें',
  'Separating tracks': 'ट्रैक अलग हो रहे हैं',
  'Processing on this device…': 'डिवाइस पर प्रोसेस हो रहा है…',
  'Vocal Remover': 'वोकल रिमूवर',
  'Pitcher': 'पिच',
  'Key & BPM': 'की और BPM',
  'Cutter': 'कटर',
  'Joiner': 'जॉइनर',
  'Recorder': 'रिकॉर्डर',
  'Karaoke': 'कराओके',
  'Tap Tempo': 'टैप टेम्पो',
  'Recent on-device splits.': 'फ़ोन पर हाल में बाँटे गए गाने।',
  '4 editable stems': '4 एडिट करने योग्य ट्रैक',
  'Split a song to see it here.': 'यहाँ देखने के लिए गाना बाँटें।',
  'Advanced export': 'एडवांस एक्सपोर्ट',
  'Format': 'फ़ॉर्मैट',
  'Channels': 'चैनल',
  'Trim range': 'ट्रिम रेंज',
  'Fade in': 'फ़ेड इन',
  'Fade out': 'फ़ेड आउट',
  'Tempo': 'टेम्पो',
  'Pitch': 'पिच',
  'Peak normalize': 'पीक नॉर्मलाइज़',
  'Noise reduction': 'शोर कम करें',
  'Save processed mix': 'मिक्स सेव करें',
  'Preparing export': 'एक्सपोर्ट तैयार हो रहा है',
  'Retry': 'फिर कोशिश करें',
  'Export saved': 'एक्सपोर्ट सेव हो गया',
  'Share sheet opened': 'शेयर मेन्यू खुला',
  'Estimated time left': 'अनुमानित समय बाकी',
  'Process all': 'सभी गाने बाँटें',
  'Queued after this track': 'इसके बाद कतार में',
  'Batch complete': 'सभी गाने प्रोसेस हो गए',
  'Delete split': 'स्प्लिट हटाएँ',
  'MIDI melody estimate': 'MIDI धुन का अनुमान',
  'REAPER project': 'REAPER प्रोजेक्ट',
  'Share sheet': 'शेयर मेन्यू',
  'Save to': 'सेव करें',
  'Your audio stays on this device. No account, uploads, or website redirects.':
      'ऑडियो आपके फ़ोन पर रहता है। कोई अकाउंट, अपलोड या वेबसाइट नहीं।',
  'The bundled model uses your phone’s CPU. Longer songs take more time and memory.':
      'AI मॉडल आपके फ़ोन के CPU पर चलता है। लंबे गानों में ज़्यादा समय और मेमोरी लगती है।',
  'No uploads or analytics. Recent splits are kept in private app storage.':
      'न अपलोड, न एनालिटिक्स। हाल के स्प्लिट ऐप की निजी स्टोरेज में हैं।',
};

class _ExportOptions extends StatefulWidget {
  const _ExportOptions({required this.studio, required this.t});
  final StudioController studio;
  final String Function(String) t;
  @override
  State<_ExportOptions> createState() => _ExportOptionsState();
}

class _ExportOptionsState extends State<_ExportOptions> {
  late var format = widget.studio.formats.contains('wav')
      ? 'wav'
      : widget.studio.formats.first;
  var channels = 'stereo';
  var destination = 'folder';
  var normalize = false;
  var denoise = false;
  var tempo = 1.0;
  var pitch = 0.0;
  var fadeIn = 0.0;
  var fadeOut = 0.0;
  var bitrate = 160;
  late RangeValues range = RangeValues(0, duration);
  double get duration =>
      widget.studio.split.frames / widget.studio.split.sampleRate;
  String get _rangeLabel =>
      _time((range.start * 1000).round(), 1000) +
      ' – ' +
      _time((range.end * 1000).round(), 1000);
  String Function(String) get t => widget.t;

  @override
  Widget build(BuildContext context) {
    final maxFade = math.min(8.0, math.max(0.0, (range.end - range.start) / 2));
    final valid = range.end > range.start && maxFade >= 0;
    return SizedBox(
      height: MediaQuery.sizeOf(context).height * .85,
      child: Column(
        children: [
          Padding(
            padding: const EdgeInsets.symmetric(horizontal: 16),
            child: _section(
              context,
              t('Advanced export'),
              t('Settings apply to this export only.'),
            ),
          ),
          Expanded(
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 10, 16, 16),
              children: [
                ListTile(
                  title: Text(t('Format')),
                  contentPadding: EdgeInsets.zero,
                  trailing: DropdownButton<String>(
                    value: format,
                    onChanged: (v) {
                      if (v != null) setState(() => format = v);
                    },
                    items: [
                      for (final value in widget.studio.formats)
                        DropdownMenuItem(
                          value: value,
                          child: Text(switch (value) {
                            'wav' => 'WAV · lossless',
                            'flac' => 'FLAC · lossless',
                            'm4a' => 'M4A · AAC',
                            _ => value.toUpperCase(),
                          }),
                        ),
                    ],
                  ),
                ),
                if (!['wav', 'flac'].contains(format))
                  ListTile(
                    title: Text(t('Bitrate')),
                    contentPadding: EdgeInsets.zero,
                    trailing: DropdownButton<int>(
                      value: bitrate,
                      onChanged: (v) {
                        if (v != null) setState(() => bitrate = v);
                      },
                      items: [
                        for (final value in [96, 160, 256])
                          DropdownMenuItem(
                            value: value,
                            child: Text(value.toString() + ' kbps'),
                          ),
                      ],
                    ),
                  ),
                ListTile(
                  title: Text(t('Channels')),
                  contentPadding: EdgeInsets.zero,
                  trailing: DropdownButton<String>(
                    value: channels,
                    onChanged: (v) {
                      if (v != null) setState(() => channels = v);
                    },
                    items: [
                      DropdownMenuItem(
                        value: 'stereo',
                        child: Text(t('Stereo')),
                      ),
                      DropdownMenuItem(value: 'mono', child: Text(t('Mono'))),
                    ],
                  ),
                ),
                ListTile(
                  title: Text(t('Save to')),
                  contentPadding: EdgeInsets.zero,
                  trailing: DropdownButton<String>(
                    value: destination,
                    onChanged: (v) {
                      if (v != null) setState(() => destination = v);
                    },
                    items: [
                      DropdownMenuItem(
                        value: 'folder',
                        child: Text(t('Choose file location')),
                      ),
                      DropdownMenuItem(
                        value: 'downloads',
                        child: Text(t('Music / Downloads')),
                      ),
                      DropdownMenuItem(
                        value: 'share',
                        child: Text(t('Share sheet')),
                      ),
                    ],
                  ),
                ),
                const Divider(),
                Text(t('Trim range') + '  ·  ' + _rangeLabel),
                RangeSlider(
                  values: range,
                  min: 0,
                  max: duration,
                  labels: RangeLabels(
                    range.start.toStringAsFixed(1) + ' s',
                    range.end.toStringAsFixed(1) + ' s',
                  ),
                  semanticFormatterCallback: (v) =>
                      v.toStringAsFixed(1) + ' seconds',
                  onChanged: duration <= 0
                      ? null
                      : (value) => setState(() {
                          range = value;
                          final allowed = math.min(
                            8.0,
                            math.max(0.0, (range.end - range.start) / 2),
                          );
                          fadeIn = math.min(fadeIn, allowed);
                          fadeOut = math.min(fadeOut, allowed);
                        }),
                ),
                _slider(
                  t('Fade in'),
                  fadeIn,
                  0,
                  maxFade,
                  ' s',
                  (v) => fadeIn = v,
                ),
                _slider(
                  t('Fade out'),
                  fadeOut,
                  0,
                  maxFade,
                  ' s',
                  (v) => fadeOut = v,
                ),
                _slider(
                  t('Tempo'),
                  tempo,
                  .5,
                  2,
                  '×',
                  (v) => tempo = v,
                  decimals: 2,
                ),
                _slider(
                  t('Pitch'),
                  pitch,
                  -12,
                  12,
                  ' st',
                  (v) => pitch = v,
                  divisions: 24,
                  decimals: 0,
                ),
                SwitchListTile(
                  title: Text(t('Peak normalize')),
                  value: normalize,
                  contentPadding: EdgeInsets.zero,
                  onChanged: (v) => setState(() => normalize = v),
                ),
                SwitchListTile(
                  title: Text(t('Noise reduction')),
                  value: denoise,
                  subtitle: Text(
                    t('Reduces low-level noise; it can affect quiet details.'),
                  ),
                  contentPadding: EdgeInsets.zero,
                  onChanged: (v) => setState(() => denoise = v),
                ),
              ],
            ),
          ),
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 8, 16, 16),
            child: SizedBox(
              width: double.infinity,
              child: FilledButton.icon(
                icon: const Icon(Icons.save_alt_rounded),
                label: Text(t('Save processed mix')),
                onPressed: !valid
                    ? null
                    : () => Navigator.pop(context, <String, Object?>{
                        'format': format,
                        'channels': channels,
                        'destination': destination,
                        'start': range.start,
                        'end': range.end,
                        'fade_in': fadeIn,
                        'fade_out': fadeOut,
                        'tempo': tempo,
                        'pitch': pitch,
                        'normalize': normalize,
                        'denoise': denoise,
                        'bitrate': bitrate,
                      }),
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _slider(
    String label,
    double value,
    double min,
    double max,
    String unit,
    ValueChanged<double> update, {
    int? divisions,
    int decimals = 1,
  }) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Text(label + '  ·  ' + value.toStringAsFixed(decimals) + unit),
      Semantics(
        label: label,
        child: Slider(
          value: value.clamp(min, max).toDouble(),
          min: min,
          max: max,
          divisions: divisions,
          label: value.toStringAsFixed(decimals) + unit,
          semanticFormatterCallback: (v) => v.toStringAsFixed(decimals) + unit,
          onChanged: max > min ? (v) => setState(() => update(v)) : null,
        ),
      ),
    ],
  );
}
