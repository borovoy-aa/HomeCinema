import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/dot_card.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  const native = MethodChannel('dot-card-test');
  const card = 'NODE01 · карточка последней ошибки\nКод: SEARCH_BACKOFF\n';

  testWidgets('preview first, exactly one explicit TXT share, confirmed clear', (tester) async {
    final calls = <MethodCall>[];
    var available = true;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
      calls.add(call);
      if (call.method == 'dotCardPreview') {
        return available ? {'text': card, 'preview': 'local-preview'} : <String, Object?>{};
      }
      if (call.method == 'dotCardClear') available = false;
      if (call.method == 'dotCardShare' || call.method == 'dotCardClear') return true;
      throw PlatformException(code: 'unexpected');
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, null));
    await tester.pumpWidget(const MaterialApp(home: DotCardScreen(native: native)));
    await tester.pumpAndSettle();
    expect(find.text(card), findsOneWidget);
    expect(calls.map((call) => call.method), ['dotCardPreview']);
    final share = find.widgetWithText(FilledButton, 'Поделиться TXT');
    await tester.ensureVisible(share);
    await tester.tap(share);
    await tester.pumpAndSettle();
    expect(calls.where((call) => call.method == 'dotCardShare').length, 1);
    expect(calls.last.arguments, {'preview': 'local-preview', 'consent': true});
    expect(tester.widget<FilledButton>(share).onPressed, isNull);
    final clear = find.text('Очистить карточку');
    await tester.ensureVisible(clear);
    await tester.tap(clear);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Отмена'));
    await tester.pumpAndSettle();
    expect(calls.where((call) => call.method == 'dotCardClear'), isEmpty);
    await tester.tap(clear);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Очистить'));
    await tester.pumpAndSettle();
    expect(calls.where((call) => call.method == 'dotCardClear').length, 1);
    expect(find.text(card), findsNothing);
    expect(tester.widget<FilledButton>(share).onPressed, isNull);
    expect(find.textContaining('Это не означает'), findsOneWidget);
  });

  testWidgets('unavailable preview is not a success or a share', (tester) async {
    final methods = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
      methods.add(call.method);
      throw PlatformException(code: 'unavailable');
    });
    addTearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, null));
    await tester.pumpWidget(const MaterialApp(home: DotCardScreen(native: native)));
    await tester.pumpAndSettle();
    expect(find.textContaining('Не удалось подготовить'), findsOneWidget);
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, 'Поделиться TXT')).onPressed, isNull);
    expect(methods, ['dotCardPreview']);
  });
}
