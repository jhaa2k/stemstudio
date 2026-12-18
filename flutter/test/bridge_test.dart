import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:stemstudio/studio_controller.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('Decodes progress and sanitizes malformed numeric fields', () {
    final state = SplitSnapshot.decode({
      'working': true,
      'progress': 140,
      'session': 'one',
      'frames': 400,
      'position': double.nan,
      'sampleRate': 0,
    });
    expect(state.working, isTrue);
    expect(state.progress, 100);
    expect(state.position, 0);
    expect(state.ready, isTrue);
  });

  test(
    'Requests actual device picker and deduplicates its URI results',
    () async {
      const channel = MethodChannel('stemstudio/native');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      final calls = <String>[];
      messenger.setMockMethodCallHandler(channel, (call) async {
        calls.add(call.method);
        if (call.method == 'pickAudio') {
          return {
            'uris': [
              {'uri': 'content://test/song', 'title': 'One'},
              {'uri': 'content://test/song', 'title': 'Duplicate'},
            ],
          };
        }
        return <String, Object?>{};
      });
      final studio = StudioController();
      addTearDown(() {
        studio.dispose();
        messenger.setMockMethodCallHandler(channel, null);
      });
      await studio.pick();
      expect(calls, contains('pickAudio'));
      expect(studio.queue.single.title, 'One');
    },
  );
}
