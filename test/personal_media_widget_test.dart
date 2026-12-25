import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/personal_media.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  const channel = MethodChannel('node01/test/personal_media');
  testWidgets('Local folder picker, scan, open and revoke are only explicit actions', (tester) async {
    final calls = <String>[];
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'personalMediaStatus':
          return {'selected': false, 'permission': false};
        case 'personalMediaChoose':
          return {'selected': true, 'permission': true};
        case 'personalMediaScan':
          return {
            'selected': true, 'permission': true, 'revision': 'snapshot',
            'scanned': 3, 'folders': 1, 'truncated': false,
            'files': [{'id': 0, 'name': 'My video.mp4', 'mime': 'video/mp4', 'bytes': 1048576}]
          };
        case 'personalMediaOpen':
          expect(call.arguments, {'revision': 'snapshot', 'id': 0});
          return true;
        case 'personalMediaForget':
          return {'selected': false, 'permission': false};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home: PersonalMediaScreen(native: channel)));
    await tester.pumpAndSettle();
    expect(calls, ['personalMediaStatus']);
    await tester.tap(find.text('Выбрать папку'));
    await tester.pumpAndSettle();
    expect(calls, ['personalMediaStatus', 'personalMediaChoose']);
    await tester.tap(find.text('Обновить список'));
    await tester.pumpAndSettle();
    final file = find.text('My video.mp4');
    await tester.ensureVisible(file);
    await tester.tap(file);
    await tester.pumpAndSettle();
    expect(calls.last, 'personalMediaOpen');
    final forget = find.text('Отключить папку');
    await tester.ensureVisible(forget);
    await tester.tap(forget);
    await tester.pumpAndSettle();
    expect(calls.last, 'personalMediaForget');
    expect(file, findsNothing);
    messenger.setMockMethodCallHandler(channel, null);
  });
}
