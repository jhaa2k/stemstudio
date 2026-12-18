import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:stemstudio/main.dart' as studio;

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  testWidgets(
    'Flutter app processes offline demo into four native stems',
    (tester) async {
      final prefs = await SharedPreferences.getInstance();
      await prefs.setBool('hint-dismissed', true);
      await prefs.setBool('onboarded', true);
      await prefs.setBool('onboarding-complete', true);
      studio.main();
      await tester.pump(const Duration(seconds: 2));
      const bridge = MethodChannel('stemstudio/native');
      final demo = find.text('Try a demo clip');
      if (demo.evaluate().isNotEmpty) {
        await tester.ensureVisible(demo);
        await tester.tap(demo);
        await tester.pump();
      } else {
        // Avoid modal/tutorial wording coupling while exercising the Dart–Android bridge.
        await bridge.invokeMethod<Object?>('startDemo');
      }
      Map<Object?, Object?>? result;
      for (var tick = 0; tick < 190; tick++) {
        await tester.runAsync(
          () => Future<void>.delayed(const Duration(seconds: 1)),
        );
        await tester.pump(const Duration(milliseconds: 230));
        result = await bridge.invokeMapMethod<Object?, Object?>('getState', {
          'includeWaveforms': false,
        });
        if (result?['working'] != true &&
            (result?['frames'] as num? ?? 0) > 0 &&
            result?['metadataStatus'] == 'ready')
          break;
      }
      expect(
        result?['frames'],
        greaterThan(0),
        reason: result?['message']?.toString(),
      );
      final waves = await bridge.invokeMapMethod<Object?, Object?>(
        'getWaveforms',
      );
      final stems = waves?['waveforms'] is Map
          ? waves!['waveforms'] as Map
          : waves;
      for (final name in ['vocals', 'bass', 'drums', 'other']) {
        expect(stems?[name], isA<List>());
        expect((stems![name] as List).isNotEmpty, isTrue);
      }
      await bridge.invokeMethod<void>('setMix', {
        'gains': [0.0, 0.5, 1.0, 1.0],
      });
      await bridge.invokeMethod<void>('seek', {'frame': 22050});
      final seeked = await bridge.invokeMapMethod<Object?, Object?>(
        'getState',
        {'includeWaveforms': false},
      );
      expect(seeked?['position'], 22050);
      final exports = await bridge.invokeMapMethod<Object?, Object?>('save', {
        'kind': 'mix',
        'format': 'wav',
        'destination': 'downloads',
      });
      expect(exports?['saved'], isTrue);
      expect(exports?['uri'], startsWith('content://media/'));
    },
    timeout: const Timeout(Duration(minutes: 4)),
  );
}
