import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/personal_media.dart';
import 'package:homecinema/ui/media_doctor.dart';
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
  testWidgets('Smart Play explicitly inspects one video and never claims TV support', (tester) async {
    final calls = <String>[];
    final messenger = tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (call) async {
      calls.add(call.method);
      switch (call.method) {
        case 'personalMediaStatus':
          return {'selected': true, 'permission': true};
        case 'personalMediaScan':
          return {
            'selected': true, 'permission': true, 'revision': 'media',
            'scanned': 2, 'folders': 0, 'truncated': false,
            'files': [
              {'id': 0, 'name': 'Video.mp4', 'mime': 'video/mp4', 'bytes': 100},
              {'id': 1, 'name': 'Photo.jpg', 'mime': 'image/jpeg', 'bytes': 200},
            ],
          };
        case 'personalMediaInspect':
          expect(call.arguments, {'revision': 'media', 'id': 0});
          return {
            'status': 'ok', 'tvCompatibility': 'unknown',
            'video': [{'codec': 'H.265 / HEVC', 'width': 1920, 'height': 1080, 'fps': 24.0}],
            'audio': [{'codec': 'AAC', 'channels': 2, 'sampleRate': 48000}],
            'durationMs': 60000, 'averageMbps': 12.5,
          };
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home: PersonalMediaScreen(native: channel)));
    await tester.pumpAndSettle();
    expect(calls, ['personalMediaStatus']);
    await tester.tap(find.text('Обновить список'));
    await tester.pumpAndSettle();
    expect(calls, ['personalMediaStatus', 'personalMediaScan']);
    final action = find.byTooltip('Проверить видео');
    expect(action, findsOneWidget);
    await tester.ensureVisible(action);
    await tester.tap(action);
    await tester.pumpAndSettle();
    expect(calls, ['personalMediaStatus', 'personalMediaScan', 'personalMediaInspect']);
    expect(find.text('Smart Play · проверка видео'), findsOneWidget);
    expect(find.text('H.265 / HEVC · 1920 × 1080 · 24 кадр/с'), findsOneWidget);
    expect(find.textContaining('12.5 Мбит/с'), findsOneWidget);
    final tv = find.text('Совместимость ТВ не проверена');
    await tester.scrollUntilVisible(tv, 120, scrollable: find.byType(Scrollable).last);
    expect(tv, findsOneWidget);
    await tester.tap(find.byTooltip('Закрыть проверку'));
    await tester.pumpAndSettle();
    expect(find.text('Video.mp4'), findsOneWidget);
    messenger.setMockMethodCallHandler(channel, null);
  });
  testWidgets('Smart Play budget limit does not call file broken or invent bitrate', (tester) async {
    tester.view.physicalSize = const Size(360, 640);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    await tester.pumpWidget(const MaterialApp(home: Scaffold(body: MediaDoctorSheet(
      name: 'Test local video', report: {'status': 'limited', 'tvCompatibility': 'unknown'},
    ))));
    await tester.pumpAndSettle();
    expect(find.textContaining('Достигнут лимит чтения метаданных'), findsOneWidget);
    expect(find.textContaining('Средний битрейт файла (оценка)'), findsNothing);
    await tester.scrollUntilVisible(find.text('Совместимость ТВ не проверена'), 120);
    expect(find.text('Совместимость ТВ не проверена'), findsOneWidget);
    expect(tester.takeException(), isNull);
  });
}
