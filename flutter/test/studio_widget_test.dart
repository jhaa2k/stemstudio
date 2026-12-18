import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:stemstudio/main.dart';

void main() {
  testWidgets('compact Studio picker: add and submit a real channel job', (tester) async {
    tester.view.physicalSize = const Size(360, 760);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    SharedPreferences.setMockInitialValues({});
    const channel = MethodChannel('stemstudio/native');
    final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    var submitted = false;
    var opened = false;
    messenger.setMockMethodCallHandler(channel, (call) async {
      switch (call.method) {
        case 'pickAudio':
          opened = true;
          return {'uris': [{'uri':'content://audio/test','title':'Demo pickup.wav'}]};
        case 'startSplit':
          submitted = true;
          expect((call.arguments as Map)['uri'], 'content://audio/test');
          return true;
        case 'getState':
          return {'working':submitted,'progress':submitted?35:0,'status':submitted?'processing':'idle'};
        default:
          return null;
      }
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel,null));
    await tester.pumpWidget(const StemStudio());
    await tester.pumpAndSettle();
    expect(find.text('StemStudio'), findsOneWidget);
    await tester.ensureVisible(find.text('Choose audio files'));
    await tester.tap(find.text('Choose audio files'));
    await tester.pumpAndSettle();
    expect(opened, isTrue);
    final track = find.text('Demo pickup.wav');
    await tester.scrollUntilVisible(track, 160);
    await tester.tap(track);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 600));
    expect(submitted, isTrue);
    expect(find.text('35%'), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
