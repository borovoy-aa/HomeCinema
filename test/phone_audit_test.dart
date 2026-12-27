import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/omni_navigation.dart';
import 'package:homecinema/ui/network_routes.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  test('Nested shortcuts retain the originating tab', () {
    final nav = OmniNavigation()
      ..select(OmniTab.streams)
      ..open(OmniPage.files)
      ..open(OmniPage.browser, rememberOrigin: true)
      ..open(OmniPage.phoneResources, rememberOrigin: true)
      ..open(OmniPage.resourceCharts);
    for (final expected in [
      OmniPage.phoneResources,
      OmniPage.browser,
      OmniPage.files,
      OmniPage.streams,
    ]) {
      expect(nav.back(), isTrue);
      expect(nav.current, expected);
    }
    expect(nav.back(), isFalse);
  });

  test('Stable navigation migration restores nested page and survives tab switching',(){
    final nav=OmniNavigation()..restore({'page':'omni:files','path':['streams']});
    expect(nav.current,OmniPage.files);
    expect(nav.current.tab,OmniTab.streams);
    nav.select(OmniTab.home);expect(nav.current,OmniPage.home);
    nav.select(OmniTab.streams);expect(nav.current,OmniPage.files);
    expect(nav.recordScroll(OmniPage.files,225.0),isTrue);
    final restored=OmniNavigation()..restore(nav.snapshot());
    expect(restored.scrollFor(OmniPage.files),225.0);
    expect(restored.back(),isTrue);expect(restored.current,OmniPage.streams);
    expect(omniPageForKey('television'),OmniPage.televisions);
    expect(omniPageForKey('server'),OmniPage.cinema);
    expect(omniPageForKey(2),isNull);
  });

  testWidgets(
    'Compact phone with larger text retains all five tabs and long device name',
    (tester) async {
      tester.view.physicalSize = const Size(640, 1200);
      tester.view.devicePixelRatio = 2;
      tester.platformDispatcher.textScaleFactorTestValue = 1.3;
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
      const title = 'Гостиная · большой телевизор с Android TV';
      final channel = tester.binding.defaultBinaryMessenger;
      channel.setMockMethodCallHandler(native, (call) async {
        if (call.method == 'load') {
          return call.arguments['key'] == 'tvs'
              ? jsonEncode([
                  {
                    'name': title,
                    'host': '192.168.0.7',
                    'port': 5555,
                    'id': id,
                    'installed': true,
                  },
                ])
              : '';
        }
        if (call.method == 'state') {
          return {
            'ready': true,
            'active': true,
            'linked.$id': true,
            'seen.$id': 0,
            'ack.$id': '1:ok',
            'torrReady': true,
            'castSupported': true,
            'panelReady': true,
            'panelUrl': 'https://192.168.0.6:18762/panel/',
            'dropState': 'idle',
            'dropCapacity': 1500000,
          };
        }
        return null;
      });
      addTearDown(() => channel.setMockMethodCallHandler(native, null));
      await tester.pumpWidget(const HomeCinema());
      await tester.pumpAndSettle();
      expect(find.text(title), findsOneWidget);
      for (final name in [
        'cinema',
        'home',
        'streams',
        'settings',
        'television',
      ]) {
        final tab = find.byKey(ValueKey('omni:$name'));
        expect(tab.hitTestable(), findsOneWidget);
        await tester.tap(tab);
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        await tester.drag(find.byType(Scrollable).first, const Offset(0, -400));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
      }
      await tester.pumpWidget(const SizedBox.shrink());
    },
  );

  for (final change in [
    'paused',
    'replaced',
    'error',
    'different network',
    'active source',
  ]) {
    testWidgets('Search evidence is invalidated on $change', (tester) async {
      var refreshed = false;
      var queries = 0;
      final channel = tester.binding.defaultBinaryMessenger;
      channel.setMockMethodCallHandler(native, (call) async {
        switch (call.method) {
          case 'networkRouteStamp':
            return refreshed && change == 'different network' ? 2 : 1;
          case 'networkReadiness':
            return {
              'parser': {'status': 'ready'},
              'sourcesEnabled': 1,
            };
          case 'scopedProxyStatus':
            if (refreshed && change == 'error') {
              throw PlatformException(code: 'unreachable');
            }
            if (refreshed && change == 'active source') {
              return {
                'status': 'active',
                'sourceName': 'Second',
                'mode': 'embedded',
                'profile': 1,
                'sourceId': 2,
                'searchSelection': 'second',
              };
            }
            return {
              'status': 'off',
              'sourcesEnabled': 1,
              'sources': [
                {
                  'id': 1,
                  'eligible': true,
                  'name': 'Test',
                  'selection': refreshed && change == 'replaced'
                      ? 'new'
                      : 'original',
                  if (refreshed && change == 'paused') 'retryAfterSeconds': 120,
                },
              ],
            };
          case 'scopedProxySearchCheck':
            queries++;
            return {'status': 'ok', 'count': 4};
        }
        return null;
      });
      addTearDown(() => channel.setMockMethodCallHandler(native, null));
      await tester.pumpWidget(
        const MaterialApp(home: NetworkRoutesScreen(native: native)),
      );
      await tester.pumpAndSettle();
      final test = find.text('Проверить поиск');
      await tester.ensureVisible(test);
      await tester.pumpAndSettle();
      expect(test.hitTestable(), findsOneWidget);
      await tester.tap(test);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Проверить').last);
      await tester.pumpAndSettle();
      expect(find.text('Результаты поиска получены'), findsOneWidget);
      refreshed = true;
      await tester.tap(find.byTooltip('Обновить состояние'));
      await tester.pumpAndSettle();
      expect(find.text('Результаты поиска получены'), findsNothing);
      if (change == 'paused') {
        expect(find.text('Поиск временно приостановлен'), findsOneWidget);
      }
      if (change == 'error') {
        expect(find.text('Поиск ещё не проверен'), findsNothing);
      }
      expect(queries, 1);
      expect(tester.takeException(), isNull);
    });
  }
}
