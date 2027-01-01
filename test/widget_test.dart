import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/telemetry_view.dart';
import 'package:homecinema/palette.dart';
import 'package:material_ui/material_ui.dart';

import 'dart:ui' as ui;
import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';

Future<void> selectOmniTab(WidgetTester tester, String tab) async {
  final key=tab=='files'?'streams':tab;
  // A repeated tap returns to the root of a restored nested tab.
  await tester.tap(find.byKey(ValueKey('omni:$key')));
  await tester.pumpAndSettle();
  await tester.tap(find.byKey(ValueKey('omni:$key')));
  await tester.pumpAndSettle();
  if(tab=='files'){
    final item=find.widgetWithText(ListTile,'Файлы');
    await tester.ensureVisible(item);await tester.tap(item);await tester.pumpAndSettle();
  }
}

// Existing management scenarios start from the real entry in each configuration.
Future<void> openTvManagement(WidgetTester tester) async {
  await selectOmniTab(tester, 'television');
  if (!const bool.fromEnvironment('NODE01_TV_TOOLKIT')) return;
  final card = find.byKey(const ValueKey('tv-toolkit-card'));
  expect(card, findsOneWidget);
  Future<void> tapEntry(String label) async {
    final item = find.descendant(of: card, matching: find.text(label));
    await tester.ensureVisible(item);
    await tester.pumpAndSettle();
    expect(item.hitTestable(), findsOneWidget);
    await tester.tap(item);
    await tester.pumpAndSettle();
  }
  await tapEntry('Подробнее');
  await tapEntry('Подключение');
  expect(card, findsNothing);
}

Future<void> goServerSection(WidgetTester tester, String title) async {
  if (title == 'Обзор') { await selectOmniTab(tester, 'cinema'); return; }
  if (title == 'Файлы') { await selectOmniTab(tester, 'files'); return; }
  if (title == 'Нагрузка') {
    await tester.tap(find.byKey(const ValueKey('station-monitor-entry')));
    await tester.pumpAndSettle(); return;
  }
  final cinema = title == 'Расширения' || title == 'Источники';
  await selectOmniTab(tester, cinema ? 'cinema' : 'settings');
  final section = find.widgetWithText(ListTile, title);
  if (section.hitTestable().evaluate().isEmpty) {
    await tester.scrollUntilVisible(section, 220, scrollable: find.byType(Scrollable).first);
  }
  await tester.ensureVisible(section);
  await tester.pumpAndSettle();
  await tester.tap(section);
  await tester.pumpAndSettle();
}

Future<void> openShot(WidgetTester tester, String screen) async {
  const tabs = {'Главная':'home','Телевизоры':'television', 'Кино':'cinema', 'Файлы':'files',
    'Трансляции':'streams', 'Настройки':'settings'};
  if (screen == 'Расширения') { await goServerSection(tester, screen); return; }
  await selectOmniTab(tester, tabs[screen]!);
}

void main() {
  test('Starter additions affect only the chosen TV and are idempotent', () {
    const tv='0123456789abcdef0123456789abcdef', other='fedcba9876543210fedcba9876543210';
    final old=builtin(catalog.first);
    final base=amended(defaults(),{'plugins':[old]});
    final next=amended(base,starterPatch(base,tv,localStarter())!);
    expect((next['plugins'] as List).first,old);
    expect(localStarter().every((p)=>tvOverrides(next,tv)[p['url']]==true),isTrue);
    expect(tvOverrides(next,other),isEmpty);
    expect((next['plugins'] as List).skip(1).every((p)=>p['enabled']==false),isTrue);
    expect(starterPatch(next,tv,localStarter()),isNull);
  });
  test('NODE01 identity uses distinct health and interaction colors with clear contrast', () {
    double contrast(Color light, Color dark) =>
        (light.computeLuminance()+0.05)/(dark.computeLuminance()+0.05);
    expect(accent, isNot(successColor));
    expect(cyan, isNot(successColor));
    expect({loadCpu, loadRam, loadReceive, loadSend}.length, 4);
    expect(contrast(accent, bg), greaterThanOrEqualTo(4.5));
    expect(contrast(ink, surface), greaterThanOrEqualTo(4.5));
    expect(contrast(dim, surface), greaterThanOrEqualTo(4.5));
    expect(contrast(successColor, surface), greaterThanOrEqualTo(4.5));
    expect(contrast(accent, glow), greaterThanOrEqualTo(4.5));
  });
  test('Load history is bounded, preserves missing data and handles clock resets', () {
    final history = LoadHistory();
    expect(history.add(0, {'appCpu':3,'appRssMb':200}), true);
    expect(history.add(1000, {'appCpu':99}), false);
    for(var i=1;i<=150;i++) {
      history.add(i*3000, {'appCpu':i,'appRssMb':200+i,'rxMbps':i==149 ? -1 : i/2});
    }
    expect(history.points.length, LoadHistory.limit);
    expect(history.points.last.cpu, 150);
    expect(history.points[history.points.length-2].rx, isNull);
    expect(history.points.first.ms, greaterThanOrEqualTo(history.points.last.ms-LoadHistory.windowMs));
    expect(history.add(500, {'appCpu':double.nan}), true);
    expect(history.points.length, 1);
    expect(history.points.single.cpu, isNull);
    expect(metricNumber({'rxMbps':double.infinity},'rxMbps'), '—');
  });
  test('Only local addresses for media services', () {
    expect(checkedUrl('192.168.3.27:8090/'), 'http://192.168.3.27:8090');
    for (final s in [
      'http://127.0.0.1',
      'file:///etc/passwd',
      '192.168.1.1?apikey=test',
      'https://outside.example',
      'http://key@10.0.0.1:99',
    ]) {
      expect(() => checkedUrl(s), throwsFormatException);
    }
  });
  test('Extensions must have an explicit JS path', () {
    expect(
      checkedUrl('https://example.org/a.js', plugin: true),
      'https://example.org/a.js',
    );
    expect(
      () => checkedUrl('http://other.example/test.js', plugin: true),
      throwsFormatException,
    );
  });
  test('No duplicates or two variants of online.js', () {
    final a = builtin(catalog.first);
    expect(
      () => amended(defaults(), {
        'plugins': [a, a],
      }),
      throwsFormatException,
    );
    expect(
      () => amended(defaults(), {
        'plugins': [
          {'url': '/online.js'},
          {'url': '/mi8-live.js'},
        ],
      }),
      throwsFormatException,
    );
  });
  test(
    'Owned runtime migration retains extensions but removes old servers',
    () {
      final plugin = builtin(catalog.first);
      final old = {
        'rev': 8,
        'embedded': false,
        'parser': 'http://10.0.0.4:9696',
        'apiKey': 'old',
        'torrent': 'http://10.0.0.4:8090',
        'plugins': [plugin],
      };
      final migrated = ownedProfile(old);
      expect(migrated['rev'], 9);
      expect(migrated['plugins'], [plugin]);
      expect(migrated['managedParser'], false);
      expect(migrated.containsKey('apiKey'), false);
      expect(migrated.containsKey('parser'), false);
      expect(ownedProfile(migrated), migrated);
    },
  );
  test('Portable profile excludes private addresses, credentials, inline scripts and IDs', () {
    final cfg = {
      ...defaults(),
      'managedParser': true,
      'apiKey': 'secret',
      'tvs': ['private-id'],
      'plugins': [
        {...builtin(catalog.first), 'enabled': false},
        {'url': 'http://192.168.0.1/plugin.js', 'source': 'private-script'},
        {
          'url': 'https://public.example/plugin.js',
          'source': 'source-not-exported',
        },
      ],
    };
    final exported = portableProfile(cfg);
    final encoded = jsonEncode(exported);
    expect(encoded, isNot(contains('secret')));
    expect(encoded, isNot(contains('192.168')));
    expect(encoded, isNot(contains('source-not-exported')));
    expect(encoded, isNot(contains('private-id')));
    expect((parsePortableProfile(encoded)['plugins'] as List).length, 2);
    expect(
      (parsePortableProfile(encoded)['plugins'] as List).first['enabled'],
      false,
    );
  });
  test('Online variants can be installed together but only one enabled', () {
    final next = amended(defaults(), {
      'plugins': [
        {'url': 'https://example.com/online.js', 'enabled': true},
        {'url': 'https://example.com/mi8-live.js', 'enabled': false},
      ],
    });
    expect(next['plugins'].length, 2);
    expect(
      () => amended(next, {
        'plugins': [
          {'url': 'https://example.com/online.js', 'enabled': true},
          {'url': 'https://example.com/mi8-live.js', 'enabled': true},
        ],
      }),
      throwsFormatException,
    );
  });
  test('TV exceptions inherit, remain local, and are pruned when plugins are removed', () {
    const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    const other = 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
    final plugin = builtin(catalog.first);
    final url = plugin['url'] as String;
    final cfg = amended(defaults(), {'plugins': [plugin], 'tvOverrides': {
      id: {url: false, 'missing': true}, 'invalid': {url: true}
    }});
    expect(tvOverrides(cfg, id), {url: false});
    expect(tvOverrides(cfg, other), isEmpty);
    expect(pluginEnabledFor(plugin, tvOverrides(cfg, id)), false);
    expect(pluginEnabledFor(plugin, tvOverrides(cfg, other)), true);
    expect(ownedProfile(cfg), cfg);
    expect(portableProfile(cfg).containsKey('tvOverrides'), false);
    expect(amended(cfg, {'plugins': []}).containsKey('tvOverrides'), false);
    expect(() => amended(defaults(), {
      'plugins': [{'url': '/online.js'}, {'url': '/mi8-live.js', 'enabled': false}],
      'tvOverrides': {id: {'/mi8-live.js': true}},
    }), throwsFormatException);
  });
  test('One-extension rollback preserves other extensions and TV overrides', () {
    const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    final a = {...builtin(catalog.first), 'enabled': false};
    final b = builtin(catalog[1]);
    final cfg = amended(defaults(), {'plugins': [a, b], 'tvOverrides': {id: {a['url']: true}}});
    final list = restorePluginCode(cfg, a['url'] as String, 'previous code')!;
    final reverted = amended(cfg, {'plugins': list});
    expect(reverted['rev'], cfg['rev'] + 1);
    expect(reverted['plugins'][0], {...a, 'source': 'previous code'});
    expect(reverted['plugins'][1], b);
    expect(tvOverrides(reverted, id), {a['url']: true});
    expect(restorePluginCode(reverted, a['url'] as String, 'previous code'), isNull);
  });
  test('Encrypted backup restores only allowed profile fields and validates scripts', () {
    final p = {...builtin(catalog.first), 'enabled': false};
    final encoded = jsonEncode({
      'format': 'node01-encrypted-profile-1', 'managedParser': true,
      'plugins': [p], 'apiKey': 'secret', 'tvOverrides': {'private': true},
    });
    final patch = parseEncryptedProfile(encoded);
    expect(patch, {'managedParser': true, 'plugins': [p]});
    expect(() => parseEncryptedProfile(jsonEncode({
      'format': 'node01-encrypted-profile-1', 'managedParser': false,
      'plugins': [{...p, 'url': 'file:///private.js'}],
    })), throwsFormatException);
  });
  test('Only the applied revision counts', () {
    expect(amended(defaults(), {'rev': 0})['rev'], 2);
    expect(syncStatus('2:ok', 3), contains('Нет'));
    expect(syncStatus('3:ok', 3), contains('Настройки применены'));
    expect(syncStatus('3:pending', 3), contains('Откройте Lampa'));
  });
  test('Catalog does not duplicate installed built-ins including disabled ones', () {
    final disabled = {...builtin(catalog.first), 'enabled': false};
    final installed = builtin(catalog[1]);
    expect(availableBuiltins([disabled, installed]), catalog.skip(2).toList());
    expect(availableBuiltins(catalog.map(builtin).toList()), isEmpty);
    expect(availableBuiltins([]), catalog);
  });
  test('Saved ACK never means current network connection', () {
    const id = 'tv';
    final state = {'ready': true, 'ack.tv': '3:ok', 'linked.tv': true};
    expect(tvConnection(state, id), contains('не ответила'));
    expect(tvConnection({...state, 'seen.tv': 5}, id), contains('на связи'));
    expect(tvConnection({...state, 'seen.tv': 61}, id), contains('1 минуту'));
    expect(tvConnection({...state, 'seen.tv': 122}, id), contains('2 минуты'));
    expect(
      tvConnection({...state, 'seen.tv': 151}, id),
      contains('Нет свежей'),
    );
    expect(
      tvConnection({...state, 'ready': false, 'seen.tv': 1}, id),
      contains('недоступен'),
    );
    expect(tvConnection({'ready': true}, id), contains('Не привязан'));
  });
  test('Status distinguishes disabled, API available, search and actual video', () {
    final cfg = {...defaults(), 'managedParser': true};
    final ready = {
      'ready': true, 'active': true, 'torrReady': true, 'parserReady': true,
      'indexersEnabled': 0, 'onlineReady': true, 'wantedOnline': true,
    };
    final rows = serviceRows(ready, cfg);
    expect(serverHeadline(ready), 'Сервер доступен');
    expect(rows.map((r) => r['level']), ['ok', 'warn', 'ok']);
    expect(rows.last['detail'], contains('видео отдельно не проверено'));
    expect(serviceRows({...ready, 'ready': false, 'active': false}, cfg)
        .map((r) => r['level']), ['off', 'off', 'off']);
    expect(serviceRows({...ready, 'onlineReady': false, 'wantedOnline': false}, defaults())
        .map((r) => r['level']), ['ok', 'off', 'off']);
    expect(serviceRows({...ready, 'onlineReady': false, 'onlineProbeStatus': 'Не хватает RAM'}, cfg)
        .last['detail'], 'Не хватает RAM');
    final diagnosis = diagnosisRows(ready, cfg, 0, 0);
    expect(diagnosis.last['level'], 'off');
    expect(diagnosis.last['detail'], contains('не запускает видео'));
  });
  test('Media readiness and managed extensions report incomplete setup honestly', () {
    final cfg = {...defaults(), 'managedParser': true};
    final empty = {'ready': true, 'parserReady': true, 'indexersEnabled': 0,
      'onlineReady': false, 'wantedOnline': false};
    expect(mediaSetupSummary(empty, cfg), contains('нет источников поиска'));
    expect(mediaSetupSummary(empty, cfg), contains('онлайн выключен'));
    expect(mediaSetupSummary({...empty, 'onlineProbeBusy':true}, cfg), contains('онлайн запускается'));
    expect(mediaSetupSummary({...empty, 'indexersEnabled': 2,'onlineReady':true}, cfg), contains('поиск: 2'));
    expect(managedExtensionSummary(cfg, 'tv', null), contains('не выбраны'));
    final active=amended(cfg, {'plugins':[builtin(catalog.first)]});
    expect(managedExtensionSummary(active,'tv',null),contains('не подтверждено'));
    expect(managedExtensionSummary(active,'tv','${active['rev']}:ok'),contains('профиль подтверждён'));
    expect(managedExtensionSummary(active,'tv','${active['rev']}:error'),contains('ошибка применения'));
  });
  testWidgets('Install, server and catalog on a small screen', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    final storage = <String, String>{};
    const previewTv = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    bool previewRunning = false;
    int sample = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load':
              return storage[call.arguments['key']] ?? '';
            case 'save':
              storage[call.arguments['key']] = call.arguments['value'];
              return true;
            case 'state':
              return !previewRunning ? {'ready': false} : {
                'ready':true,'active':true,'torrReady':true,'parserReady':true,
                'onlineReady':true,'wantedOnline':true,'indexersEnabled':2,
                'indexerStatus':'Индексаторы: 2 из 2 включено',
                'linked.$previewTv':true,'seen.$previewTv':0,'ack.$previewTv':'2:ok',
                'version':'0.2.0-alpha.15','ip':'192.168.0.6',
                'castSupported':true,'panelEnabled':true,'panelReady':true,
                'panelUrl':'https://192.168.0.6:18762/panel/','panelClients':1,'dropState':'idle','dropCapacity':3221225472,
              };
            case 'metrics':
              sample++;
              return {'sampleMs':sample*15000,'ramFreeMb':2400,'ramTotalMb':4096,
                'appCpu':(sample%4+1)*2.3,'appRssMb':350+sample%4*17,
                'appProcessCount':6,'metricsBackend':'rust','batteryTemp':32.5,'batteryPercent':85,
                'diskFreeMb':12000,'diskTotalMb':64000,'rxMbps':3.2+sample%5*5.4,'txMbps':2.0+sample%3};
            case 'oledScreen': return true;
            case 'local':
              return '';
            default:
              return null;
          }
        });
    if (Platform.environment.containsKey('HC_SHOTS')) {
      await tester.runAsync(() async {
        final fonts =
            "${Platform.environment['FLUTTER_ROOT']}/bin/cache/artifacts/material_fonts";
        Future<ByteData> font(String name) async =>
            ByteData.sublistView(await File('$fonts/$name').readAsBytes());
        await (FontLoader('Onest')..addFont(File('android/app/src/main/assets/panel/onest.ttf')
              .readAsBytes().then(ByteData.sublistView))).load();
        await (FontLoader(
          'MaterialIcons',
        )..addFont(font('MaterialIcons-Regular.otf'))).load();
      });
    }
    final boundary = GlobalKey();
    Widget app = const HomeCinema();
    if (Platform.environment.containsKey('HC_SHOTS')) {
      // Flutter tests resolve unspecified button fonts to the test font Ahem.
      app = Builder(
        builder: (context) {
          final root = const HomeCinema().build(context) as MaterialApp;
          final base = root.theme!;
          final style = base.filledButtonTheme.style!;
          final label = style.textStyle!.resolve({})!;
          return MaterialApp(
            debugShowCheckedModeBanner: false,
            theme: base.copyWith(
              filledButtonTheme: FilledButtonThemeData(
                style: style.copyWith(
                  textStyle: WidgetStatePropertyAll(
                    label.copyWith(fontFamily: 'Onest'),
                  ),
                ),
              ),
            ),
            home: root.home,
          );
        },
      );
    }
    await tester.pumpWidget(RepaintBoundary(key: boundary, child: app));
    await tester.pumpAndSettle();
    expect(find.text('Добавить телевизор'), findsOneWidget);
    for (final screen in ['Главная','Телевизоры', 'Кино', 'Файлы', 'Трансляции', 'Настройки', 'Расширения']) {
      await openShot(tester, screen);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      if (Platform.environment.containsKey('HC_SHOTS')) {
        await tester.runAsync(() async {
          final img =
              await (boundary.currentContext!.findRenderObject()
                      as RenderRepaintBoundary)
                  .toImage(pixelRatio: 2);
          final bytes = await img.toByteData(format: ui.ImageByteFormat.png);
          File('build/$screen.png')
              .writeAsBytesSync(bytes!.buffer.asUint8List());
        });
      }
    }
    await tester.tap(find.text('Открыть каталог'));
    await tester.pumpAndSettle();
    expect(find.text('Назад к расширениям'), findsOneWidget);
    final catalogSwitch = find.byKey(const ValueKey('catalog:Крупные подписи'));
    await tester.scrollUntilVisible(catalogSwitch, 200, scrollable: find.byType(Scrollable).first);
    await tester.ensureVisible(catalogSwitch);
    await tester.pumpAndSettle();
    await tester.tap(catalogSwitch);
    await tester.pumpAndSettle();
    expect(storage['config'], contains('Крупные подписи'));
    await tester.pumpWidget(const SizedBox.shrink());
    if (Platform.environment.containsKey('HC_SHOTS')) {
      previewRunning = true;
      storage['tvs'] = jsonEncode([
        {'name':'TCL C635','host':'192.168.0.7','port':5555,'id':previewTv,'installed':true}
      ]);
      final current = jsonDecode(storage['config']!) as Json;
      storage['config'] = jsonEncode({...current,'managedParser':true});
      await tester.pumpWidget(RepaintBoundary(key: boundary, child: app));
      await tester.pumpAndSettle();
      for (final screen in ['Главная','Телевизоры', 'Кино', 'Файлы', 'Трансляции', 'Настройки', 'Расширения']) {
        await openShot(tester, screen);
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        await tester.runAsync(() async {
          final img = await (boundary.currentContext!.findRenderObject()
              as RenderRepaintBoundary).toImage(pixelRatio: 2);
          final bytes = await img.toByteData(format: ui.ImageByteFormat.png);
          File('build/active-$screen.png').writeAsBytesSync(bytes!.buffer.asUint8List());
          img.dispose();
        });
      }
      await selectOmniTab(tester, 'cinema');
      await tester.pumpAndSettle();
      await goServerSection(tester,'Нагрузка');await tester.pumpAndSettle();
      for(int i=0;i<5;i++){
        await tester.pump(const Duration(seconds:16));
        await tester.pumpAndSettle();
      }
      await tester.runAsync(() async {
        final img=await (boundary.currentContext!.findRenderObject() as RenderRepaintBoundary).toImage(pixelRatio:2);
        final bytes=await img.toByteData(format:ui.ImageByteFormat.png);
        File('build/monitor.png').writeAsBytesSync(bytes!.buffer.asUint8List()); img.dispose();
      });
      await tester.tap(find.text('Графики'));await tester.pumpAndSettle();
      final graph = find.text('Динамика нагрузки');
      await tester.scrollUntilVisible(graph, 400, scrollable: find.byType(Scrollable).first);
      await tester.ensureVisible(graph);
      await tester.pumpAndSettle();
      await tester.runAsync(() async {
        final img=await (boundary.currentContext!.findRenderObject() as RenderRepaintBoundary).toImage(pixelRatio:2);
        final bytes=await img.toByteData(format:ui.ImageByteFormat.png);
        File('build/graphs.png').writeAsBytesSync(bytes!.buffer.asUint8List()); img.dispose();
      });
      await goServerSection(tester,'Обзор');
      await tester.pumpAndSettle();
      await goServerSection(tester,'Нагрузка');
      await tester.pumpAndSettle();
      final oled=find.text('OLED');
      await tester.scrollUntilVisible(oled,400,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(oled);
      await tester.pumpAndSettle();
      await tester.tap(oled);
      await tester.pumpAndSettle();
      expect(find.text('NODE01 · OLED'),findsOneWidget);
      await tester.runAsync(() async {
        final img=await (boundary.currentContext!.findRenderObject() as RenderRepaintBoundary).toImage(pixelRatio:2);
        final bytes=await img.toByteData(format:ui.ImageByteFormat.png);
        File('build/oled.png').writeAsBytesSync(bytes!.buffer.asUint8List()); img.dispose();
      });
      await tester.tap(find.byTooltip('Закрыть монитор'));
      await tester.pumpAndSettle();
      await selectOmniTab(tester,'television');
      final quick=find.byKey(const ValueKey('tv-remote-entry'));
      await tester.scrollUntilVisible(quick,150,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(quick);await tester.pumpAndSettle();
      await tester.tap(quick);await tester.pumpAndSettle();
      expect(find.byType(Scrollable),findsNothing);
      await tester.runAsync(() async {
        final img=await (boundary.currentContext!.findRenderObject() as RenderRepaintBoundary).toImage(pixelRatio:2);
        final bytes=await img.toByteData(format:ui.ImageByteFormat.png);
        File('build/remote.png').writeAsBytesSync(bytes!.buffer.asUint8List()); img.dispose();
      });
      await tester.binding.handlePopRoute();await tester.pumpAndSettle();
      await tester.pumpWidget(const SizedBox.shrink());
    }
  });
  testWidgets('New viewing setup exposes source selection without changing settings automatically', (tester) async {
    tester.view.physicalSize = const Size(720,1560);
    tester.view.devicePixelRatio = 2;
    final storage = {'config':jsonEncode({...defaults(),'managedParser':true})};
    int sourceRequests=0, onlineStarts=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call) async {
      switch(call.method) {
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':return {'ready':true,'active':true,'torrReady':true,'parserReady':true,'indexersEnabled':0,'onlineReady':false};
        case 'metrics':return {'ramFreeMb':1200,'ramTotalMb':4096};
        case 'sourceCatalog':sourceRequests++;return jsonEncode([{'id':'demo','name':'Authorized fixture','installed':false}]);
        case 'startOnlineProbe':onlineStarts++;return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');await tester.pumpAndSettle();
    final hint=find.textContaining('нет включённых источников');
    await tester.scrollUntilVisible(hint,150,scrollable:find.byType(Scrollable).first);
    expect(hint,findsWidgets);
    expect(sourceRequests,0);expect(onlineStarts,0);
    final online=find.text('Включить онлайн (Lampac)');
    await tester.scrollUntilVisible(online,150,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(online);await tester.pumpAndSettle();
    await tester.tap(online);await tester.pumpAndSettle();
    expect(find.text('Запустить онлайн-сервер?'),findsOneWidget);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(onlineStarts,0);
    final sources=find.text('Выбрать источники поиска');
    await tester.scrollUntilVisible(sources,150,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(sources);await tester.pumpAndSettle();
    await tester.tap(sources);await tester.pumpAndSettle();
    expect(sourceRequests,1);
    expect(find.text('Authorized fixture'),findsOneWidget);
    await tester.tap(find.text('Закрыть').last);await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Unsaved catalog source offers explicit Test without a Save', (tester) async {
    tester.view.physicalSize=const Size(720,1560);tester.view.devicePixelRatio=2;
    final storage={'config':jsonEncode({...defaults(),'managedParser':true})};
    final sourceCalls=<String>[];
    bool draftFailure=false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call) async{
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':return {'ready':true,'active':true,'torrReady':true,'parserReady':true,'indexersEnabled':0,'onlineReady':false};
        case 'metrics':return {'ramFreeMb':1200,'ramTotalMb':4096};
        case 'sourceCatalog':return jsonEncode([{'id':'fixture','name':'Authorized draft fixture','installed':false,'connectionSelection':'fixture-token'}]);
        case 'testSourceDraft':
          sourceCalls.add(call.method);
          expect(call.arguments,{'id':'fixture','selection':'fixture-token','confirmed':true});
          return {'tested':!draftFailure,'saved':false,'testDispatched':true,'message':draftFailure?'Prowlarr сообщил об ошибке DNS.':'Источник не сохранён, поиск не проверен.'};
        case 'networkRouteStamp':return 1;
        case 'compareSourceDns':
          sourceCalls.add(call.method);
          expect(call.arguments,{'id':'fixture','selection':'fixture-token','networkEpoch':1,'confirmed':true});
          return {'valid':true,'summary':'DNS различается','rows':[]};
        case 'autoAddSource':
          sourceCalls.add(call.method);
          expect(call.arguments,{'id':'fixture','selection':'fixture-token','confirmed':true});
          return {'added':true,'message':'Added'};
        case 'addSource':case 'openParser':sourceCalls.add(call.method);return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await goServerSection(tester,'Источники');
    Future<void> chooseDraft() async{
      final catalog=find.text('Каталог источников');
      await tester.scrollUntilVisible(catalog,150,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(catalog);await tester.pumpAndSettle();
      await tester.tap(catalog);await tester.pumpAndSettle();
      await tester.tap(find.text('Authorized draft fixture'));await tester.pumpAndSettle();
      expect(find.text('Проверить или добавить источник?'),findsOneWidget);
    }
    await chooseDraft();
    expect(sourceCalls,isEmpty);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(sourceCalls,isEmpty);
    await chooseDraft();
    await tester.tap(find.text('Только проверить'));await tester.pumpAndSettle();
    expect(sourceCalls,['testSourceDraft']);
    expect(find.text('Источник прошёл проверку'),findsOneWidget);
    expect(find.text('Источник не сохранён, поиск не проверен.'),findsOneWidget);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(sourceCalls,['testSourceDraft']);
    draftFailure=true;
    await chooseDraft();
    await tester.tap(find.text('Только проверить'));await tester.pumpAndSettle();
    expect(sourceCalls,['testSourceDraft','testSourceDraft']);
    expect(find.text('Источник не прошёл проверку'),findsOneWidget);
    await tester.tap(find.text('Сравнить DNS'));await tester.pumpAndSettle();
    expect(find.text('DNS различается'),findsOneWidget);
    await tester.tap(find.text('Закрыть').last);await tester.pumpAndSettle();
    expect(sourceCalls,['testSourceDraft','testSourceDraft','compareSourceDns']);
    await chooseDraft();
    await tester.tap(find.text('Проверить и добавить'));await tester.pumpAndSettle();
    expect(sourceCalls,['testSourceDraft','testSourceDraft','compareSourceDns','autoAddSource']);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Saved source reserve is read-only and requires explicit confirmation', (tester) async {
    tester.view.physicalSize=const Size(720,1560);tester.view.devicePixelRatio=2;
    final storage={'config':jsonEncode({...defaults(),'managedParser':true})};
    var probes=0;final mutations=<String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call) async{
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':return {'ready':true,'active':true,'torrReady':true,'parserReady':true,'indexersEnabled':1,'onlineReady':false};
        case 'metrics':return {'ramFreeMb':1200,'ramTotalMb':4096};
        case 'sourceCatalog':return jsonEncode([
          {'id':'a','name':'Authorized saved fixture','installed':true,'enabled':true,
           'reserveSourceId':7,'reserveSelection':'fixture-token'},
          {'id':'b','name':'Custom fixture','installed':true,'enabled':true}
        ]);
        case 'diagnoseSavedAlternate':
          probes++;expect(call.arguments,{'sourceId':7,'selection':'fixture-token','confirmed':true});
          return {'tested':true,'saved':false,'address':'https://alternative.example.org/',
            'message':'Сохранённый источник не изменён, поиск не проверен.'};
        case 'autoAddSource':case 'addSource':case 'openParser':mutations.add(call.method);return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await goServerSection(tester,'Источники');
    final catalog=find.text('Каталог источников');
    await tester.scrollUntilVisible(catalog,150,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(catalog);await tester.pumpAndSettle();
    await tester.tap(catalog);await tester.pumpAndSettle();
    expect(probes,0);expect(find.text('Включён · проверить резерв'),findsOneWidget);
    expect(tester.widget<ListTile>(find.widgetWithText(ListTile,'Custom fixture')).enabled,isFalse);
    await tester.tap(find.text('Authorized saved fixture'));await tester.pumpAndSettle();
    expect(probes,0);expect(find.text('Проверить резервный адрес?'),findsOneWidget);
    await tester.tap(find.text('Проверить').last);await tester.pumpAndSettle();
    expect(probes,1);expect(find.text('Резервный адрес проверен'),findsOneWidget);
    expect(find.byWidgetPredicate((w)=>w is SelectableText && w.data=='https://alternative.example.org/'),findsOneWidget);
    expect(find.text('Скопировать адрес'),findsOneWidget);
    expect(find.textContaining('«Authorized saved fixture»'),findsOneWidget);
    expect(mutations,isEmpty);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(mutations,isEmpty);
    expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Server quick actions use saved settings and expose stale data', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    final storage = <String, String>{'config': jsonEncode(defaults())};
    bool running = false, fail = false;
    int startCalls = 0, stopCalls = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load': return storage[call.arguments['key']] ?? '';
            case 'save': storage[call.arguments['key']] = call.arguments['value']; return true;
            case 'state':
              if (fail) throw PlatformException(code: 'state');
              return {'ready': running, 'active': running, 'torrReady': running,
                'status': running ? 'Работает' : 'Выключен'};
            case 'metrics': return {'ramFreeMb': 1900, 'ramTotalMb': 4096};
            case 'start': startCalls++; running = true; return true;
            case 'stop': stopCalls++; running = false; return true;
            default: return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');
    await tester.pumpAndSettle();
    final start = find.text('Запустить сервер');
    expect(start.hitTestable(), findsOneWidget);
    expect(find.text('Повторить запуск сервера'), findsNothing);
    await tester.tap(start);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 350));
    await tester.pumpAndSettle();
    expect(startCalls, 1);
    expect(jsonDecode(storage['config']!)['rev'], 1);
    expect(find.text('Остановить сервер').hitTestable(), findsOneWidget);
    fail = true;
    await tester.pump(const Duration(seconds: 16));
    await tester.pumpAndSettle();
    expect(find.text('Нет свежих данных'), findsWidgets);
    expect(find.text('Остановить сервер'), findsNothing);
    fail = false;
    await tester.tap(find.text('Обновить состояние'));
    await tester.pumpAndSettle();
    expect(find.text('Остановить сервер').hitTestable(), findsOneWidget);
    await tester.tap(find.text('Остановить сервер'));
    await tester.pumpAndSettle();
    expect(stopCalls, 0); // Explicit confirmation before interrupting TV playback.
    await tester.tap(find.text('Отмена').last);
    await tester.pumpAndSettle();
    expect(stopCalls, 0);
    await tester.pumpWidget(const SizedBox.shrink());
  });

  testWidgets('Test session marks are explicit and do not change services', (tester) async {
    tester.view.physicalSize = const Size(720, 2600);
    tester.view.devicePixelRatio = 2;
    int started = 0;
    final marks = <bool>[];
    final storage = <String,String>{'config':jsonEncode(defaults())};
    int serviceCalls=0, nextTrace=100, syncRequests=0;
    final parents=<int>[], ended=<int>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native,(call) async {
      switch(call.method){
        case 'load': return storage[call.arguments['key']] ?? '';
        case 'state': return {'ready':true,'active':true,'testStartedAt':started,
          'traceRequestedAt':syncRequests>0?100:0,'traceExpected':2,'traceReceived':0,'tracePending':syncRequests>0};
        case 'metrics': return {'ramFreeMb':1800,'ramTotalMb':4096};
        case 'traceActionBegin': return ++nextTrace;
        case 'traceActionEnd': ended.add(call.arguments['id'] as int);return true;
        case 'requestTvLogs': syncRequests++;parents.add(call.arguments['_traceParent'] as int);return {};
        case 'testMark':
          final start=call.arguments['start'] as bool;
          marks.add(start);parents.add(call.arguments['_traceParent'] as int);started=start?1:0;return true;
        case 'start': case 'stop': serviceCalls++;return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');await tester.pumpAndSettle();
    await goServerSection(tester,'Диагностика'); await tester.pumpAndSettle();
    final begin=find.text('Отметить начало');
    await tester.scrollUntilVisible(begin,300,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(begin);await tester.pumpAndSettle();
    expect(begin.hitTestable(),findsOneWidget);await tester.tap(begin);await tester.pumpAndSettle();
    expect(marks,[true]);
    final end=find.text('Отметить завершение');
    await tester.ensureVisible(end);await tester.pumpAndSettle();
    expect(end.hitTestable(),findsOneWidget);await tester.tap(end);await tester.pumpAndSettle();
    expect(marks,[true,false]);expect(serviceCalls,0);
    final sync=find.text('Запросить журнал с ТВ');
    await tester.scrollUntilVisible(sync,-250,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(sync);await tester.pumpAndSettle();await tester.tap(sync);await tester.pumpAndSettle();
    expect(syncRequests,1);expect(parents.toSet().length,3);expect(ended,parents);
    expect(find.textContaining('Ожидаем ответ ТВ'),findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Panel pairing requires locally chosen browser role', (tester) async {
    tester.view.physicalSize=const Size(720,1560);tester.view.devicePixelRatio=2;
    final storage=<String,String>{'config':jsonEncode(defaults())};
    final pairs=<bool>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native,(call) async {
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':return {'ready':true,'active':true,'panelEnabled':true,'panelReady':true,
          'panelStatus':'Доступна по HTTPS','panelUrl':'https://192.168.0.6:18762/panel/','panelFingerprint':'test-fingerprint','panelClients':0};
        case 'metrics':return {'ramFreeMb':1800,'ramTotalMb':4096};
        case 'panelPair':
          pairs.add(call.arguments['admin'] as bool);
          return {'code':'12345678','panelUrl':'https://192.168.0.6:18762/panel/'};
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');await tester.pumpAndSettle();
    await goServerSection(tester,'Подключение браузера'); await tester.pumpAndSettle();
    final pair=find.text('Подключить браузер');
    await tester.scrollUntilVisible(pair,300,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(pair);await tester.pumpAndSettle();
    expect(pair.hitTestable(),findsOneWidget);await tester.tap(pair);await tester.pumpAndSettle();
    expect(pairs,isEmpty);
    await tester.tap(find.text('Просмотр').last);await tester.pumpAndSettle();
    expect(pairs,[false]);expect(find.text('Одноразовый код · 2 минуты'),findsOneWidget);
    await tester.tap(find.text('Готово').last);await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('NODE Drop requires phone consent; receipt actions do not start services', (tester) async {
    tester.view.physicalSize=const Size(720,1560);tester.view.devicePixelRatio=2;
    final storage=<String,String>{'config':jsonEncode(defaults())};
    String drop='idle';
    var capacityKnown=false;
    final dropCalls=<String>[];
    final dropLimits=<int>[];
    int serviceCalls=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native,(call) async {
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':return {'ready':true,'active':true,'panelEnabled':true,'panelReady':true,
          'panelStatus':'Доступна по HTTPS','panelUrl':'https://192.168.0.6:18762/panel/','panelClients':1,'dropState':drop,
          if(capacityKnown) 'dropCapacity':3221225472, if(drop=='waiting') 'dropLimit':2147483648,
          if(drop=='received') 'dropName':'fixture.png',
          if(drop=='received') 'dropBytes':2097152};
        case 'metrics':return {'ramFreeMb':1800,'ramTotalMb':4096};
        case 'dropIssue':dropCalls.add(call.method);dropLimits.add(call.arguments['limit'] as int);drop='waiting';return {'code':'12345678','limit':2147483648};
        case 'dropCancel':dropCalls.add(call.method);drop='received';return true;
        case 'dropShare':dropCalls.add(call.method);return true;
        case 'dropDelete':dropCalls.add(call.method);drop='idle';return true;
        case 'start':case 'stop':serviceCalls++;return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');await tester.pumpAndSettle();
    await goServerSection(tester,'Файлы');await tester.pumpAndSettle();
    Future<void> tapVisible(String title) async {
      final f=find.text(title);
      await tester.scrollUntilVisible(f,250,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(f);await tester.pumpAndSettle();
      expect(f.hitTestable(),findsOneWidget);await tester.tap(f);await tester.pumpAndSettle();
    }
    expect(find.textContaining('Доступный объём не проверен'),findsOneWidget);
    expect(find.text('Разрешить приём файла'),findsNothing);
    expect(find.textContaining('Недостаточно свободного места'),findsNothing);
    capacityKnown=true;
    await tapVisible('Обновить состояние');
    await tapVisible('Разрешить приём файла');
    expect(dropCalls,isEmpty);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(dropCalls,isEmpty);
    await tapVisible('Разрешить приём файла');
    expect(find.textContaining('3221225472 байт'),findsWidgets);
    final menu=find.byKey(const Key('drop-quota-selector'));
    await tester.ensureVisible(menu);await tester.pumpAndSettle();await tester.tap(menu);await tester.pumpAndSettle();
    await tester.tap(find.text('До 2.00 ГиБ').last);await tester.pumpAndSettle();
    await tester.tap(find.text('Разрешить').last);await tester.pumpAndSettle();
    expect(dropLimits,[2147483648]);
    expect(dropCalls,['dropIssue']);expect(find.text('NODE Drop · код приёма'),findsOneWidget);
    await tester.tap(find.text('Готово').last);await tester.pumpAndSettle();
    await tapVisible('Отменить приём');
    await tapVisible('Передать файл');
    expect(dropCalls,['dropIssue','dropCancel','dropShare']);
    await tapVisible('Удалить файл');
    expect(dropCalls,['dropIssue','dropCancel','dropShare']);
    await tester.tap(find.text('Удалить').last);await tester.pumpAndSettle();
    expect(dropCalls,['dropIssue','dropCancel','dropShare','dropDelete']);
    expect(serviceCalls,0);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  for (final scale in [1.0,1.3]) {
  testWidgets('TV file copy requires explicit paired TV and can be revoked at ${scale}x', (tester) async {
    tester.view.physicalSize=const Size(720,1560);tester.view.devicePixelRatio=2;
    tester.platformDispatcher.textScaleFactorTestValue=scale;
    addTearDown(tester.view.resetPhysicalSize);addTearDown(tester.view.resetDevicePixelRatio);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    const a='0123456789abcdef0123456789abcdef', b='11111111111111111111111111111111', c='22222222222222222222222222222222';
    final storage=<String,String>{'config':jsonEncode(defaults()),'tvs':jsonEncode([
      {'id':a,'name':'Гостиная','host':'192.168.1.20','port':5555,'installed':true},
      {'id':b,'name':'Спальня','host':'192.168.1.21','port':5555,'installed':true},
      {'id':c,'name':'Не привязан','host':'192.168.1.22','port':5555,'installed':false},
    ])};
    final calls=<String>[];String offered='verified';int services=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call) async {
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':return {'ready':true,'active':true,'panelReady':true,'dropState':'received','dropName':'fixture.mp4','dropBytes':73400320,
          'linked.$a':true,'linked.$b':true,'linked.$c':false,'tvFileState':offered};
        case 'metrics':return {'ramFreeMb':1800,'ramTotalMb':4096};
        case 'dropOfferToTv':calls.add(call.arguments['id'] as String);offered='offered';return true;
        case 'dropCancelTv':calls.add('cancel');offered='idle';return true;
        case 'start':case 'stop':services++;return true;
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();await goServerSection(tester,'Файлы');
    Future<void> tapVisible(String title) async {
      final f=find.text(title);await tester.scrollUntilVisible(f,250,scrollable:find.byType(Scrollable).first);
      await tester.ensureVisible(f);await tester.pumpAndSettle();expect(f.hitTestable(),findsOneWidget);
      await tester.tap(f);await tester.pumpAndSettle();
    }
    expect(find.textContaining('Отзыв предложения не удаляет уже сохранённую копию.'),findsOneWidget);
    expect(find.textContaining('Сохранение и открытие проверьте на самом ТВ.'),findsOneWidget);
    expect(find.textContaining('Воспроизведение подтверждено'),findsNothing);
    await tapVisible('Сохранить на ТВ');expect(calls,isEmpty);
    expect(find.text('Куда сохранить файл?'),findsOneWidget);
    expect(find.text('Не привязан'),findsNothing);
    await tester.binding.handlePopRoute();await tester.pumpAndSettle();expect(calls,isEmpty);
    await tapVisible('Сохранить на ТВ');
    await tester.tap(find.text('Спальня'));await tester.pumpAndSettle();expect(calls,[b]);
    expect(find.textContaining('Предложение ждёт подтверждения'),findsOneWidget);
    expect(find.text('Сохранить на ТВ'),findsNothing);
    await tapVisible('Отменить передачу на ТВ');expect(calls,[b,'cancel']);
    expect(services,0);expect(tester.takeException(),isNull);await tester.pumpWidget(const SizedBox.shrink());
  });
  }
  testWidgets('Unchanged phone status does not rebuild dashboard; pause has no polls', (tester) async {
    tester.view.physicalSize=const Size(720,1560);tester.view.devicePixelRatio=2;
    const id='0123456789abcdef0123456789abcdef';
    final storage=<String,String>{'config':jsonEncode(defaults()),'tvs':jsonEncode([
      {'id':id,'name':'TCL','host':'192.168.1.20','port':5555,'installed':true}
    ])};
    var states=0,sourceReturnChecks=0;bool ready=true;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call) async {
      switch(call.method){
        case 'load':return storage[call.arguments['key']]??'';
        case 'state':
          states++;
          return {'ready':ready,'active':true,'linked.$id':true,'seen.$id':states,
            'link.$id':{'linkState':'confirmed','profileAge':states,'gatewayIp':'192.168.1.2'},
            'health':{'sampleAgeSec':states*15,'reasons':['battery']},'wifiRssi':-states-40};
        case 'metrics':return {'ramFreeMb':3000,'sampleMs':1000};
        case 'checkSources':
          expect(call.arguments['onlyIfReturned'],true);
          sourceReturnChecks++;return false; // native one-shot gate: no external parser launch
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    final title=find.byWidgetPredicate((w)=>w is Text&&w.data=='Главная'&&w.style?.fontSize==31);
    expect(title,findsOneWidget);
    final Widget first= tester.widget(title);
    final before=states;
    await tester.pump(const Duration(seconds:15));await tester.pumpAndSettle();
    expect(states,greaterThan(before));expect(identical(tester.widget(title),first),isTrue);
    ready=false;
    await tester.pump(const Duration(seconds:15));await tester.pumpAndSettle();
    expect(identical(tester.widget(title),first),isFalse);
    final pausedAt=states, returnChecksBefore=sourceReturnChecks;
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.paused);await tester.pump();
    await tester.pump(const Duration(seconds:60));expect(states,pausedAt);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.resumed);await tester.pumpAndSettle();
    expect(states,pausedAt+1);expect(sourceReturnChecks,returnChecksBefore+1);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('An in-flight metrics result is ignored after dashboard disposal', (tester) async {
    final pending = Completer<Map<String, Object>>();
    final storage = <String, String>{'config': jsonEncode(defaults())};
    bool requested = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
      switch (call.method) {
        case 'load': return storage[call.arguments['key']] ?? '';
        case 'state': return {'ready': false, 'active': false, 'version': 'test'};
        case 'metrics':
          requested = true;
          return pending.future;
        default: return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await goServerSection(tester, 'Нагрузка');
    await tester.pumpAndSettle();
    expect(requested, isTrue);
    await tester.pumpWidget(const SizedBox.shrink());
    pending.complete({'sampleMs': 15000, 'appCpu': 8});
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
  });
  testWidgets('TV Toolbox uses saved ID, diagnostic snapshot and fixed remote commands', (tester) async {
    tester.view.physicalSize=const Size(720,1560);
    tester.view.devicePixelRatio=2;
    final id = '0123456789abcdef0123456789abcdef';
    final commands=<String>[];
    final storage=<String,String>{'config':jsonEncode(defaults()),'tvs':jsonEncode([
      {'id':id,'name':'TCL','host':'192.168.1.20','port':5555,'installed':true}])};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(native,(call) async {
        switch(call.method) {
          case 'load':return storage[call.arguments['key']]??'';
          case 'state':return {'ready':true,'active':true,'linked.$id':true,'seen.$id':0};
          case 'tvInspect':
            expect(call.arguments['id'],id);expect(call.arguments['host'],isNull);
            commands.add('inspect');return {'brand':'TCL','model':'Fixture','android':'11','sdk':'30','abi':'arm64-v8a','size':'1920x1080','density':'320','ramAvailableKb':1024000,'ramTotalKb':2048000,'diskAvailableKb':2048000,'diskTotalKb':4096000,'userCount':2,'systemCount':20,'apps':['com.example.app','com.netflix.ninja'],'backend':'rust','device':'BeyondTV4','build':'fixture','optimizationProfile':'tcl_beyondtv4_30','optimizationEvidence':'board','optimizationPilot':true,'optimization':[{'package':'com.tcl.bi','reason':'telemetry','action':'REVIEW'},{'package':'com.tcl.channelplus','reason':'inputs','action':'KEEP'}]};
          case 'tvRemoteOpen':
            expect(call.arguments['id'],id);expect(call.arguments['host'],isNull);return 'fixture-session';
          case 'tvRemoteClose':
            expect(call.arguments['session'],'fixture-session');return true;
          case 'tvKey':
            expect(call.arguments['id'],id);expect(call.arguments['session'],'fixture-session');expect(call.arguments['host'],isNull);
            commands.add(call.arguments['key'] as String);return {'sent':true,'warm':false,'connectMs':100,'commandMs':30};
          case 'tvAppInfo':
            expect(call.arguments['id'],id);expect(call.arguments['pkg'],'com.netflix.ninja');
            commands.add('info');return {'package':'com.netflix.ninja','versionName':'14.3.1','enabledState':'enabled','canOpen':true,'apkBytes':1048576};
          case 'tvSettings':
            expect(call.arguments['id'],id);commands.add(call.arguments['setting'] as String);return true;
          default:return null;
        }
      });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await openTvManagement(tester);
    final quickRemote=find.byKey(const ValueKey('tv-remote-entry'));
    await tester.scrollUntilVisible(quickRemote,180,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(quickRemote);await tester.pumpAndSettle();
    await tester.tap(quickRemote);await tester.pumpAndSettle();
    expect(tester.widget<ChoiceChip>(find.widgetWithText(ChoiceChip,'Пульт')).selected,isTrue);
    await tester.binding.handlePopRoute();await tester.pumpAndSettle();
    final quickOptimize=find.byKey(const ValueKey('tv-optimization-entry'));
    await tester.scrollUntilVisible(quickOptimize,180,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(quickOptimize);await tester.pumpAndSettle();
    await tester.tap(quickOptimize);await tester.pumpAndSettle();
    expect(tester.widget<ChoiceChip>(find.widgetWithText(ChoiceChip,'Оптимизация')).selected,isTrue);
    await tester.binding.handlePopRoute();await tester.pumpAndSettle();
    final open=find.text('Управление телевизором');
    await tester.scrollUntilVisible(open,300,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(open);await tester.pumpAndSettle();
    await tester.tap(open);await tester.pumpAndSettle();
    final scan=find.text('Обновить диагностику');
    await tester.ensureVisible(scan);await tester.pumpAndSettle();
    await tester.tap(scan);await tester.pumpAndSettle();
    expect(commands,['inspect']);
    expect(find.textContaining('Fixture'),findsOneWidget);
    expect(find.text('1000 МБ'),findsOneWidget);
    expect(find.text('Оперативная память'),findsOneWidget);
    expect(find.textContaining('Последний успешный замер:'),findsOneWidget);
    expect(find.text('Хранилище на ТВ'),findsNothing);
    expect(find.text('Открыть настройки хранилища на ТВ'),findsNothing);
    expect(find.text('Внутреннее хранилище'),findsOneWidget);
    expect(find.text('2.0 ГБ'),findsOneWidget);
    expect(commands,['inspect']);
    await tester.tap(find.widgetWithText(ChoiceChip,'Оптимизация'));await tester.pumpAndSettle();
    expect(find.text('На проверку: 1'),findsOneWidget);
    expect(find.textContaining('com.tcl.bi'),findsOneWidget);
    final protected=find.text('Защищённые · 1');
    await tester.ensureVisible(protected);await tester.pumpAndSettle();
    await tester.tap(protected);await tester.pumpAndSettle();
    expect(find.textContaining('com.tcl.channelplus'),findsOneWidget);
    expect(find.text('Проверить отключение'),findsNothing);
    expect(commands,['inspect']);
    await tester.tap(find.widgetWithText(ChoiceChip,'Приложения'));await tester.pumpAndSettle();
    expect(find.text('Netflix'),findsOneWidget);
    expect(find.text('Приложения на ТВ'),findsNothing);
    expect(find.text('Открыть список приложений на ТВ'),findsNothing);
    expect(find.text('com.netflix.ninja'),findsOneWidget);
    expect(find.text('Названия нет · идентификатор пакета'),findsOneWidget);
    expect(find.text('com.example.app'),findsOneWidget);
    await tester.enterText(find.byType(TextFormField),'netflix');await tester.pumpAndSettle();
    expect(find.text('Netflix'),findsOneWidget);
    expect(find.text('com.example.app'),findsNothing);
    final gear=find.byTooltip('Сведения в телефоне');
    await tester.ensureVisible(gear);await tester.pumpAndSettle();
    await tester.tap(gear);await tester.pumpAndSettle();
    expect(commands,['inspect','info']);
    expect(find.text('14.3.1'),findsOneWidget);
    expect(find.text('1.0 МБ'),findsOneWidget);
    expect(find.textContaining('На телефоне'),findsOneWidget);
    await tester.tap(find.byTooltip('Закрыть карточку'));await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(ChoiceChip,'Пульт'));await tester.pumpAndSettle();
    final up=find.text('Вверх');await tester.ensureVisible(up);await tester.pumpAndSettle();
    await tester.tap(up);await tester.pumpAndSettle();
    expect(commands,['inspect','info','UP']);
    await tester.tap(find.byTooltip('Дополнительные действия'));await tester.pumpAndSettle();
    final storageButton=find.text('Открыть настройки хранилища на ТВ');
    await tester.tap(storageButton);await tester.pumpAndSettle();
    expect(commands,['inspect','info','UP','STORAGE']);
    expect(tester.takeException(),isNull);
    await tester.tap(find.byTooltip('Закрыть'));await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('TV change requires confirmation and can restore from journal', (tester) async {
    tester.view.physicalSize=const Size(720,1560);
    tester.view.devicePixelRatio=2;
    final id='0123456789abcdef0123456789abcdef';
    const pkg='com.google.android.youtube.tvmusic';
    Map<String,dynamic> history={};
    bool verifiedBoard=false;
    final commands=<String>[];
    final storage=<String,String>{'config':jsonEncode(defaults()),'tvs':jsonEncode([
      {'id':id,'name':'TCL','host':'192.168.1.20','port':5555,'installed':true}])};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(native,(call) async {
        switch(call.method) {
          case 'load':return storage[call.arguments['key']]??'';
          case 'state':return {'ready':true,'active':true,'linked.$id':true,'seen.$id':0};
          case 'tvChangeHistory':return history;
          case 'tvInspect':return {'brand':'TCL','model':'Fixture','android':'11','optimizationProfile':verifiedBoard?'tcl_beyondtv4_30':'generic',
            'optimizationEvidence':verifiedBoard?'board':'generic','optimizationPilot':verifiedBoard,
            'optimization':[{'package':pkg,'reason':'unused_app','action':'REVIEW'}],'backend':'rust'};
          case 'tvChangePrepare':
            expect(call.arguments['id'],id);expect(call.arguments['pkg'],pkg);
            commands.add('prepare');return {'package':pkg,'permit':'test','original':0};
          case 'tvChangeApply':
            expect(call.arguments['permit'],'test');expect(call.arguments['pkg'],pkg);
            commands.add('apply');history={'package':pkg,'phase':'disabled','active':true};return history;
          case 'tvChangeRestore':
            commands.add('restore');history={'package':pkg,'phase':'restored','active':false};return history;
          default:return null;
        }
      });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await openTvManagement(tester);
    final open=find.text('Управление телевизором');
    await tester.scrollUntilVisible(open,300,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(open);await tester.pumpAndSettle();
    await tester.tap(open);await tester.pumpAndSettle();
    final scan=find.text('Обновить диагностику');
    await tester.ensureVisible(scan);await tester.pumpAndSettle();await tester.tap(scan);await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(ChoiceChip,'Оптимизация'));await tester.pumpAndSettle();
    expect(find.text('Проверить отключение'),findsNothing);
    expect(find.textContaining('Доступны только сведения о приложениях'),findsOneWidget);
    expect(commands,isEmpty);
    verifiedBoard=true;
    final refresh=find.text('Обновить диагностику');
    await tester.scrollUntilVisible(refresh,180,scrollable:find.byType(Scrollable).last);
    await tester.ensureVisible(refresh);await tester.pumpAndSettle();await tester.tap(refresh);await tester.pumpAndSettle();
    final check=find.text('Проверить отключение');
    await tester.scrollUntilVisible(check,180,scrollable:find.byType(Scrollable).last);
    await tester.ensureVisible(check);await tester.pumpAndSettle();
    await tester.tap(check);await tester.pump();await tester.pump(const Duration(milliseconds:400));
    expect(commands,['prepare']);expect(find.text('Отключить одно приложение?'),findsOneWidget);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    expect(commands,['prepare']);
    await tester.ensureVisible(check);await tester.pumpAndSettle();
    await tester.tap(check);await tester.pump();await tester.pump(const Duration(milliseconds:400));
    await tester.tap(find.text('Отключить'));await tester.pumpAndSettle();
    expect(commands,['prepare','prepare','apply']);
    final restore=find.text('Вернуть исходное состояние');
    await tester.scrollUntilVisible(restore,150,scrollable:find.byType(Scrollable).last);
    await tester.ensureVisible(restore);await tester.pumpAndSettle();
    await tester.tap(restore);await tester.pump();await tester.pump(const Duration(milliseconds:400));
    await tester.tap(find.text('Восстановить').last);await tester.pumpAndSettle();
    expect(commands,['prepare','prepare','apply','restore']);
    expect(tester.takeException(),isNull);
    await tester.tap(find.byTooltip('Закрыть'));await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('TV Toolbox first snapshot distinguishes unknown disk and zero candidates on narrow screen', (tester) async {
    tester.view.physicalSize=const Size(720,1560);
    tester.view.devicePixelRatio=2;
    const id='0123456789abcdef0123456789abcdef';
    int inspections=0;
    final storage=<String,String>{'config':jsonEncode(defaults()),'tvs':jsonEncode([
      {'id':id,'name':'TCL','host':'192.168.1.20','port':5555,'installed':true}])};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(native,(call) async {
        switch(call.method) {
          case 'load':return storage[call.arguments['key']]??'';
          case 'state':return {'ready':true,'active':true,'linked.$id':true,'seen.$id':0};
          case 'tvChangeHistory':return {};
          case 'tvInspect':
            inspections++;
            return {'brand':'TCL','model':'Smart TV Pro','android':'11','sdk':'30',
              'device':'BeyondTV4','build':'fixture','ramAvailableKb':431*1024,'ramTotalKb':2048*1024,
              'diskAvailableKb':-1,'diskTotalKb':-1,'userCount':13,'systemCount':91,
              'apps':['com.example.app'],'optimizationProfile':'tcl_beyondtv4_30','optimizationEvidence':'board','optimizationPilot':true,'backend':'rust',
              'firmwareId':inspections<3?'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa':'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',
              'optimization':[{'package':'com.tcl.channelplus','reason':'inputs','action':'KEEP'}]};
          default:return null;
        }
      });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await openTvManagement(tester);
    final open=find.text('Управление телевизором');
    await tester.scrollUntilVisible(open,300,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(open);await tester.pumpAndSettle();
    await tester.tap(open);await tester.pumpAndSettle();
    tester.view.physicalSize=const Size(640,1280);
    tester.platformDispatcher.textScaleFactorTestValue=1.3;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    await tester.pumpAndSettle();
    final diagnosticAction=find.text('Обновить диагностику');
    final toolboxList=find.byType(ListView).last;
    for(var i=0;i<8&&diagnosticAction.hitTestable().evaluate().isEmpty;i++){
      await tester.drag(toolboxList,const Offset(0,-140));
      await tester.pumpAndSettle();
    }
    expect(diagnosticAction.hitTestable(),findsOneWidget);
    await tester.tap(diagnosticAction.hitTestable());await tester.pumpAndSettle();
    expect(inspections,1);
    final ram=find.text('431 МБ');
    for(var i=0;i<8&&ram.evaluate().isEmpty;i++){
      await tester.drag(toolboxList,const Offset(0,-140));await tester.pumpAndSettle();
    }
    expect(ram,findsOneWidget);
    expect(find.text('Нет данных'),findsOneWidget);
    expect(find.text('ТВ не вернул показатель'),findsOneWidget);
    await tester.tap(find.widgetWithText(ChoiceChip,'Оптимизация'));await tester.pumpAndSettle();
    expect(find.text('Нет кандидатов'),findsOneWidget);
    final needsTwo=find.textContaining('Нужно два валидных замера');
    await tester.scrollUntilVisible(needsTwo,150,scrollable:find.byType(Scrollable).last);
    expect(needsTwo,findsOneWidget);
    expect(find.textContaining('Доступная RAM: 0 МБ'),findsNothing);
    final scan=find.text('Обновить диагностику');
    for(var i=0;i<8&&scan.hitTestable().evaluate().isEmpty;i++){
      await tester.drag(toolboxList,const Offset(0,-140));await tester.pumpAndSettle();
    }
    expect(scan.hitTestable(),findsOneWidget);
    await tester.tap(scan.hitTestable());await tester.pumpAndSettle();
    expect(inspections,2);
    expect(find.text('Доступная RAM: 0 МБ'),findsOneWidget);
    expect(find.textContaining('Свободно на диске:'),findsNothing);
    // Same display build but a changed actual fingerprint must reset the baseline.
    for(var i=0;i<8&&scan.hitTestable().evaluate().isEmpty;i++){
      await tester.drag(toolboxList,const Offset(0,-140));await tester.pumpAndSettle();
    }
    await tester.tap(scan.hitTestable());await tester.pumpAndSettle();
    expect(inspections,3);
    expect(find.text('Доступная RAM: 0 МБ'),findsNothing);
    expect(tester.takeException(),isNull);
    await tester.tap(find.byTooltip('Закрыть'));await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Health Guard uses shared Rust snapshot and can be disabled', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    var guard = true;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(native, (call) async {
        switch (call.method) {
          case 'load': return '';
          case 'save': return true;
          case 'state': return {'ready': true, 'active': true, 'health': {
            'enabled': guard, 'severity': 'critical', 'critical': 1,
            'warning': 0, 'known': 63, 'sampleAgeSec': 2, 'backend': 'rust', 'deferred': guard}};
          case 'metrics': return {};
          case 'healthGuard': guard = call.arguments['enabled'] == true; return true;
          default: return null;
        }
      });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');
    await tester.pumpAndSettle();
    await goServerSection(tester,'Нагрузка'); await tester.pumpAndSettle();
    final guardSettings=find.text('Настройка защиты');
    await tester.scrollUntilVisible(guardSettings,250,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(guardSettings);await tester.pumpAndSettle();
    await tester.tap(guardSettings);await tester.pumpAndSettle();
    final toggle = find.text('Защита от новых запусков');
    await tester.scrollUntilVisible(toggle, 300, scrollable: find.byType(Scrollable).first);
    await tester.ensureVisible(toggle);
    await tester.pumpAndSettle();
    expect(find.text('Критическая нагрузка'), findsOneWidget);
    expect(find.textContaining('Критично · Температура батареи'), findsOneWidget);
    expect(find.textContaining('Расчёт: Rust'), findsOneWidget);
    expect(find.textContaining('Новые запуски модулей отложены'), findsOneWidget);
    await tester.tap(toggle);
    await tester.pumpAndSettle();
    expect(guard, false);
    expect(find.textContaining('Новые запуски модулей отложены'), findsNothing);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Monitor entry racing state refresh never labels old metrics current', (tester) async {
    tester.view.physicalSize=const Size(720,1560);
    tester.view.devicePixelRatio=2;
    Completer<Map<String,dynamic>>? pending;
    var samples=0;
    var cpu=3.0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'load':return '';
        case 'save':return true;
        case 'state':return pending!=null?pending.future:{'ready':true,'active':true};
        case 'metrics':samples++;return {'sampleMs':samples*15000,'appCpu':cpu,'ramFreeMb':1500};
        default:return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await goServerSection(tester,'Нагрузка');expect(find.text('3.0 %'),findsOneWidget);
    pending=Completer<Map<String,dynamic>>();cpu=9.0;
    await tester.tap(find.byKey(const ValueKey('omni:streams')));await tester.pump();
    await tester.tap(find.byKey(const ValueKey('station-monitor-entry')));await tester.pump();
    expect(find.text('3.0 %'),findsNothing);
    expect(find.textContaining('Нет свежего замера'),findsWidgets);
    final done=pending;pending=null;done.complete({'ready':true,'active':true});
    await tester.pumpAndSettle();
    expect(find.text('9.0 %'),findsOneWidget);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Monitor polls only visible metrics and OLED samples more slowly', (tester) async {
    var metrics=0, states=0;
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      switch(call.method){
        case 'load':return '';
        case 'save':return true;
        case 'state':states++;return {'ready':true,'active':true};
        case 'metrics':metrics++;return {'sampleMs':metrics*3000,'ramFreeMb':1200,'appPssMb':37.0};
        case 'oledScreen':return true;
      }
      return null;
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    expect(metrics,0);
    await goServerSection(tester,'Нагрузка');await tester.pumpAndSettle();
    final baseline=metrics, stateBaseline=states;
    expect(baseline,greaterThan(0));
    await tester.pump(const Duration(seconds:3));await tester.pumpAndSettle();
    expect(metrics,baseline+1);
    expect(states,stateBaseline);
    final oled=find.text('OLED');
    await tester.ensureVisible(oled);await tester.pumpAndSettle();
    await tester.tap(oled);await tester.pumpAndSettle();
    final oledBaseline=metrics;
    await tester.pump(const Duration(seconds:6));await tester.pumpAndSettle();
    expect(metrics,oledBaseline);
    await tester.pump(const Duration(seconds:9));await tester.pumpAndSettle();
    expect(metrics,oledBaseline+1);
    await tester.tap(find.byTooltip('Закрыть монитор'));await tester.pumpAndSettle();
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.paused);await tester.pump();
    final pausedBaseline=metrics;
    await tester.pump(const Duration(seconds:18));
    expect(metrics,pausedBaseline);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.hidden);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.inactive);
    tester.binding.handleAppLifecycleStateChanged(ui.AppLifecycleState.resumed);await tester.pumpAndSettle();
    expect(metrics,greaterThan(pausedBaseline));
    await selectOmniTab(tester,'home');await tester.pumpAndSettle();
    final homeBaseline=metrics;
    await tester.pump(const Duration(seconds:18));await tester.pumpAndSettle();
    expect(metrics,homeBaseline);
    await tester.pumpWidget(const SizedBox.shrink());
    expect(tester.takeException(),isNull);
  });
  testWidgets('Resource panel distinguishes device RAM and visible process RSS', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load': return '';
            case 'save': return true;
            case 'state': return {'ready': false, 'active': false};
            case 'metrics': return {'ramFreeMb': 1900, 'ramTotalMb': 4096,
              'appRssMb': 384, 'appProcessCount': 3, 'lowMemory': true, 'moduleMetrics': {'torr': {'count': 2, 'rssMb': 128, 'cpu': 5.5}}};
            default: return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');
    await tester.pumpAndSettle();
    await goServerSection(tester,'Нагрузка'); await tester.pumpAndSettle();
    final lowMemory=find.text('Android сообщает о нехватке памяти');
    await tester.scrollUntilVisible(lowMemory,200,scrollable:find.byType(Scrollable).first);
    expect(lowMemory,findsOneWidget);
    await selectOmniTab(tester,'cinema');await goServerSection(tester,'Нагрузка');
    await tester.ensureVisible(find.text('Модули'));await tester.pumpAndSettle();
    await tester.tap(find.text('Модули'));await tester.pumpAndSettle();
    final rss = find.text('RAM процессов NODE01');
    await tester.scrollUntilVisible(rss, 320, scrollable: find.byType(Scrollable).first);
    await tester.ensureVisible(rss);
    await tester.pumpAndSettle();
    expect(rss.hitTestable(), findsOneWidget);
    expect(find.text('384 МБ'), findsOneWidget);
    expect(find.text('Видимых процессов: 3 · сумма RSS'), findsOneWidget);
    expect(find.textContaining('Общие страницы могут учитываться'), findsOneWidget);
    expect(find.text('CPU: 5.5% · RAM: 128 МБ · процессов: 2'), findsOneWidget);
    expect(find.text('Нет измерения группы'), findsNWidgets(2));
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('OLED mode requires explicit keep-awake and exits safely; appearance stays local', (tester) async {
    tester.view.physicalSize=const Size(720,1560);
    tester.view.devicePixelRatio=2;
    final storage=<String,String>{};
    final screens=<List<bool>>[];
    int sample=0,starts=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(native,(call) async {
        switch(call.method){
          case 'load':return storage[call.arguments['key']]??'';
          case 'save':storage[call.arguments['key']]=call.arguments['value']; return true;
          case 'state':return {'ready':true,'active':true,'torrReady':true};
          case 'metrics':return {'sampleMs':++sample*15000,'appCpu':3.2,'appRssMb':250,'ramFreeMb':1300};
          case 'oledScreen':screens.add([call.arguments['enabled'] as bool,call.arguments['keepAwake'] as bool]);return true;
          case 'start':starts++;return true;
          default:return null;
        }
      });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');
    await tester.pumpAndSettle();
    await goServerSection(tester,'Нагрузка'); await tester.pumpAndSettle();
    final oled=find.text('OLED');
    await tester.scrollUntilVisible(oled,400,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(oled);
    await tester.pumpAndSettle();
    await tester.tap(oled);
    await tester.pumpAndSettle();
    expect(find.text('NODE01 · OLED'),findsOneWidget);
    expect(screens,[[true,false]]);
    await tester.tap(find.byType(Switch).last);
    await tester.pumpAndSettle();
    expect(screens,[[true,false],[true,true]]);
    await tester.tap(find.byTooltip('Закрыть монитор'));
    await tester.pumpAndSettle();
    expect(screens,[[true,false],[true,true],[false,false]]);
    await goServerSection(tester,'Оформление и экран');await tester.pumpAndSettle();
    final reduced=find.text('Уменьшить движение');
    await tester.scrollUntilVisible(reduced,350,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(reduced);
    await tester.pumpAndSettle();
    await tester.tap(reduced);
    await tester.pumpAndSettle();
    expect(storage['reduceMotion'],'true');
    final lock=find.text('Показатели на экране блокировки');
    await tester.scrollUntilVisible(lock,250,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(lock);
    await tester.pumpAndSettle();
    await tester.tap(lock);
    await tester.pumpAndSettle();
    expect(storage['lockMetrics'],'true');
    expect(jsonDecode(storage['config']!)['rev'],1);
    expect(starts,0);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Goal navigation exposes update, tools and cross-feature back on narrow screens', (tester) async {
    tester.view.physicalSize = const Size(720, 1480);
    tester.view.devicePixelRatio = 2;
    tester.platformDispatcher.textScaleFactorTestValue = 1.3;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    final calls = <String>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          calls.add(call.method);
          switch (call.method) {
            case 'load': return '';
            case 'save': return true;
            case 'state': return {'ready': false, 'active': false,
              'castSupported':true, 'panelReady':false};
            default: return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    for (final key in ['home','cinema','television','streams']) {
      expect(find.byKey(ValueKey('omni:$key')).hitTestable(), findsOneWidget);
      await selectOmniTab(tester,key);
      await selectOmniTab(tester,'settings');
      expect(find.text('Проверить обновление').hitTestable(), findsOneWidget);
    }
    expect(tester.getSize(find.byKey(const ValueKey('station-monitor-entry'))).height,greaterThanOrEqualTo(48));
    await goServerSection(tester, 'Нагрузка');
    expect(find.text('Назад к настройкам').hitTestable(), findsOneWidget);
    expect(find.text('Графики').hitTestable(),findsOneWidget);
    await tester.tap(find.text('Графики'));await tester.pumpAndSettle();
    expect(find.text('Назад к монитору').hitTestable(),findsOneWidget);
    await tester.binding.handlePopRoute();await tester.pumpAndSettle();
    await tester.binding.handlePopRoute();
    await tester.pumpAndSettle();
    expect(find.text('Проверить обновление').hitTestable(), findsOneWidget);
    await selectOmniTab(tester,'streams');
    expect(find.text('Видео с iPhone или ПК'), findsOneWidget);
    await selectOmniTab(tester,'files');
    final shortcut = find.text('Настроить подключение браузера');
    await tester.scrollUntilVisible(shortcut, 150, scrollable: find.byType(Scrollable).first);
    await tester.ensureVisible(shortcut); await tester.pumpAndSettle();
    await tester.tap(shortcut); await tester.pumpAndSettle();
    expect(find.text('Назад к файлам').hitTestable(), findsOneWidget);
    await tester.binding.handlePopRoute(); await tester.pumpAndSettle();
    expect(tester.widget<NavigationBar>(find.byType(NavigationBar)).selectedIndex, 3);
    await goServerSection(tester,'Расширения');
    await tester.tap(find.text('Открыть каталог').hitTestable());
    await tester.pumpAndSettle();
    expect(find.text('Назад к расширениям').hitTestable(), findsOneWidget);
    await tester.binding.handlePopRoute(); await tester.pumpAndSettle();
    expect(find.text('Открыть каталог').hitTestable(), findsOneWidget);
    expect(calls, isNot(contains('start')));
    expect(calls, isNot(contains('deploy')));
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
 
  testWidgets('Narrow screen with larger text keeps launch action visible', (tester) async {
    tester.view.physicalSize = const Size(640, 1440);
    tester.view.devicePixelRatio = 2;
    tester.platformDispatcher.textScaleFactorTestValue = 1.3;
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load': return '';
            case 'save': return true;
            case 'state': return {'ready': false, 'active': false};
            default: return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');
    await tester.pumpAndSettle();
    expect(find.text('Запустить сервер').hitTestable(), findsOneWidget);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Restore creates a new revision without changing server flags', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    final current = {...defaults(), 'rev': 5, 'managedParser': true, 'plugins': [builtin(catalog[1])]};
    final previous = {...defaults(), 'rev': 1, 'plugins': [builtin(catalog[0])]};
    final storage = <String, String>{'config': jsonEncode(current)};
    bool restarted = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load':
              return storage[call.arguments['key']] ?? '';
            case 'save':
              storage[call.arguments['key']] = call.arguments['value'];
              return true;
            case 'state':
              return {'ready': false};
            case 'profileHistory':
              return jsonEncode([{'id':'snapshot','rev':1,'plugins':1,'time':1000}]);
            case 'profileSnapshot':
              return jsonEncode(previous);
            case 'start':
              restarted = true;
              return true;
            default:
              return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');
    await tester.pumpAndSettle();
    await goServerSection(tester,'Резервные копии'); await tester.pumpAndSettle();
    final target = find.text('История настроек / откат расширений');
    await tester.scrollUntilVisible(target, 400, scrollable: find.byType(Scrollable).first, maxScrolls: 30);
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
    expect(target.hitTestable(), findsOneWidget);
    await tester.tap(target);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.textContaining('Редакция № 1').hitTestable(), findsOneWidget);
    await tester.tap(find.textContaining('Редакция № 1'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    expect(find.text('Вернуть').hitTestable(), findsOneWidget);
    await tester.tap(find.text('Вернуть').last);
    await tester.pumpAndSettle();
    final result = jsonDecode(storage['config']!) as Map;
    expect(result['rev'], 6);
    expect(result['managedParser'], true);
    expect(result['plugins'], previous['plugins']);
    expect(restarted, false);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Edit one TV extension without restarting or changing global flags', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    const first = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    const second = 'bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
    final plugin = builtin(catalog.first);
    final storage = <String, String>{
      'config': jsonEncode(amended(defaults(), {'plugins': [plugin]})),
      'deviceScope': jsonEncode({'id':first,'global':true}),
      'tvs': jsonEncode([
        {'name': 'TCL', 'host': '192.168.0.7', 'port': 5555, 'id': first},
        {'name': 'Xiaomi', 'host': '192.168.0.8', 'port': 5555, 'id': second},
      ]),
    };
    bool restarted = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load': return storage[call.arguments['key']] ?? '';
            case 'save': storage[call.arguments['key']] = call.arguments['value']; return true;
            case 'state': return {'ready': true, 'active': true};
            case 'start': restarted = true; return true;
            default: return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await openTvManagement(tester);
    final target = find.text('Расширения для этого ТВ').first;
    await tester.scrollUntilVisible(target, 350, scrollable: find.byType(Scrollable).first);
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
    await tester.tap(target);
    await tester.pumpAndSettle();
    expect(find.text('Профиль выбранного ТВ'), findsOneWidget);
    expect(find.text('TCL'), findsOneWidget);
    expect(find.text('Настроено 1 из 1'), findsOneWidget);
    final toggle=find.byKey(ValueKey('enabled:${plugin['url']}'));
    final list = find.byType(ListView).first;
    // A lazily built card can be mounted below the navigation bar. Scroll
    // until the actual control, rather than its render object, is tappable.
    for (var i = 0; i < 8 && toggle.hitTestable().evaluate().isEmpty; i++) {
      await tester.drag(list, const Offset(0, -180));
      await tester.pumpAndSettle();
    }
    expect(toggle.hitTestable(), findsOneWidget);
    await tester.tap(toggle.hitTestable());
    await tester.pumpAndSettle();
    final zero = find.text('Настроено 0 из 1');
    for (var i = 0; i < 8 && zero.hitTestable().evaluate().isEmpty; i++) {
      await tester.drag(list, const Offset(0, 180));
      await tester.pumpAndSettle();
    }
    expect(zero.hitTestable(), findsOneWidget);
    final changeScope=find.byKey(const ValueKey('extension-scope'));
    await tester.scrollUntilVisible(changeScope, -160, scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(changeScope);await tester.pumpAndSettle();
    await tester.tap(changeScope);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Xiaomi').last);
    await tester.pumpAndSettle();
    expect(find.text('Профиль выбранного ТВ'), findsOneWidget);
    expect(find.text('Xiaomi'), findsOneWidget);
    expect(find.text('Настроено 1 из 1'), findsOneWidget);
    final cfg = jsonDecode(storage['config']!) as Json;
    expect(cfg['rev'], 3);
    expect(cfg['plugins'], [plugin]);
    expect(tvOverrides(cfg, first), {plugin['url']: false});
    expect(tvOverrides(cfg, second), isEmpty);
    final scope=jsonDecode(storage['deviceScope']!) as Map;
    expect(scope['id'], second);
    expect(scope['global'], false);
    await tester.pumpWidget(const SizedBox.shrink());
    await tester.pumpWidget(const HomeCinema());await tester.pumpAndSettle();
    await goServerSection(tester, 'Расширения');await tester.pumpAndSettle();
    expect(find.text('Xiaomi'), findsOneWidget);
    expect((tester.widget(find.byKey(const ValueKey('extensions-device'))) as ChoiceChip).selected, true);
    await tester.tap(find.byKey(const ValueKey('extensions-global')));
    await tester.pumpAndSettle();
    expect(find.text('Общие настройки'),findsOneWidget);
    expect((jsonDecode(storage['deviceScope']!) as Map)['global'],true);
    expect(restarted, false);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Single selected TV has no dropdown; active gateway does not invite restart',
      (tester) async {
    tester.view.devicePixelRatio = 1;
    tester.view.physicalSize = const Size(320,560);
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);
    const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    final local = <String,String>{
      'tvs': jsonEncode([{'id':id,'name':'TCL','host':'192.168.1.9','port':5555,'installed':true}]),
      'config': jsonEncode(defaults()),
    };
    var starts=0, installs=0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(native,(call) async {
        switch(call.method) {
          case 'load': return local[call.arguments['key']]??'';
          case 'save': local[call.arguments['key']]=call.arguments['value'];return true;
          case 'state': return {'ready':true,'active':true,'torrReady':false,
            'torrStatus':'Процесс работает · ожидаем API','linked.$id':true};
          case 'metrics': return {'ramFreeMb':1000,'ramTotalMb':4096};
          case 'start': starts++;return true;
          case 'deploy': installs++;return true;
          default: return null;
        }
      });
    await tester.pumpWidget(MaterialApp(builder:(context,child)=>MediaQuery(
      data:MediaQuery.of(context).copyWith(textScaler:const TextScaler.linear(1.3)),
      child:child!),home:const Dashboard()));await tester.pumpAndSettle();
    expect(tester.takeException(),isNull);
    expect(find.text('TCL'), findsOneWidget);
    expect(find.byKey(const ValueKey('television-scope')), findsNothing);
    expect(find.text('Lampa не ответила'),findsOneWidget);
    final open=find.text('Открыть Lampa на ТВ');
    await tester.scrollUntilVisible(open,120,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(open);await tester.pumpAndSettle();
    expect(open.hitTestable(),findsOneWidget);
    await tester.tap(open);await tester.pumpAndSettle();
    expect(find.text('Откройте Lampa на TCL'),findsOneWidget);
    await tester.tap(find.text('Отмена').last);await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');await tester.pumpAndSettle();
    final waiting=find.textContaining('Локальный шлюз уже работает.');
    await tester.scrollUntilVisible(waiting,120,scrollable:find.byType(Scrollable).first);
    expect(waiting,findsOneWidget);
    expect(find.text('Повторить запуск сервера'),findsNothing);
    expect(starts,0);expect(installs,0);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('TV installation, connection and acknowledgement are distinct; stale state is not live', (tester) async {
    tester.view.physicalSize = const Size(640, 1500);
    tester.view.devicePixelRatio = 2;
    const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    final storage = <String, String>{
      'tvs': jsonEncode([{'name':'TCL','host':'192.168.0.7','port':5555,'id':id,'installed':true}]),
    };
    bool fail = false;
    int deploys = 0;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(native, (call) async {
      switch(call.method) {
        case 'load': return storage[call.arguments['key']] ?? '';
        case 'save': storage[call.arguments['key']] = call.arguments['value']; return true;
        case 'state':
          if(fail) throw PlatformException(code:'state');
          return {'ready':true,'active':true,'linked.$id':true,'seen.$id':0,'ack.$id':'1:ok'};
        case 'deploy': deploys++; return true;
        default: return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await openTvManagement(tester);
    final client = find.textContaining('Клиент: ранее установлен через NODE01');
    await tester.scrollUntilVisible(client, 200, scrollable: find.byType(Scrollable).first);
    await tester.ensureVisible(client);
    await tester.pumpAndSettle();
    expect(client, findsOneWidget);
    await tester.drag(find.byType(Scrollable).first, const Offset(0, 800));
    await tester.pumpAndSettle();
    expect(find.textContaining('Lampa на связи'), findsOneWidget);
    expect(find.text('Настройки применены · профиль № 1'), findsOneWidget);
    fail = true;
    await tester.pump(const Duration(seconds:16));
    await tester.pumpAndSettle();
    expect(find.text('Нет свежих данных'), findsWidgets);
    expect(find.text('Профиль: нет свежего подтверждения'), findsOneWidget);
    expect(find.textContaining('Lampa на связи'), findsNothing);
    final update = find.text('Проверить состояние клиента');
    await tester.scrollUntilVisible(update, 200, scrollable: find.byType(Scrollable).first);
    await tester.ensureVisible(update);
    await tester.pumpAndSettle();
    await tester.tap(update);
    await tester.pumpAndSettle();
    expect(deploys, 0);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('TV action follows verified package state and never updates unknown/current client', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    const id = 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    final storage = <String, String>{
      'tvs': jsonEncode([{'name':'TCL','host':'192.168.0.7','port':5555,'id':id}]),
    };
    var current = 11;
    var calls = 0;
    var deploys = 0;
    Map report(String result) => {'status': current == 0 ? 'absent' : current < 11 ? 'outdated' : current == 11 ? 'current' : 'newer',
      'current': current, 'target': 11, 'result': result};
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
      switch(call.method) {
        case 'load': return storage[call.arguments['key']] ?? '';
        case 'save': storage[call.arguments['key']] = call.arguments['value']; return true;
        case 'state': return {'ready':true,'active':true,'linked.$id':true,'seen.$id':0,'ack.$id':'1:ok'};
        case 'checkTvClient': calls++; return report('checked');
        case 'deploy':
          expect(call.arguments['mode'], 'install');
          deploys++;
          current = 11;
          return report('installed');
        default: return null;
      }
    });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await openTvManagement(tester);
    Future<void> tapClient(String text) async {
      final target = find.text(text);
      if (target.evaluate().isEmpty) {
        for (var i=0;i<4 && target.evaluate().isEmpty;i++) {
          await tester.drag(find.byType(ListView).first, const Offset(0, 200));
          await tester.pumpAndSettle();
        }
      }
      await tester.scrollUntilVisible(target, 180, scrollable: find.byType(Scrollable).first);
      await tester.ensureVisible(target);
      await tester.pumpAndSettle();
      await tester.tap(target);
      await tester.pumpAndSettle();
    }
    expect(find.text('Обновить Lampa'), findsNothing);
    expect(find.text('Установить Lampa'), findsNothing);
    await tapClient('Проверить состояние клиента');
    expect(calls, 1);
    expect(find.text('Клиент уже актуален · сборка 11'), findsOneWidget);
    expect(find.text('Обновить Lampa'), findsNothing);
    expect(find.text('Установить Lampa'), findsNothing);
    expect(deploys, 0);
    current = 9;
    await tapClient('Проверить версию ещё раз');
    expect(find.text('Обновить Lampa'), findsOneWidget);
    expect(find.text('Установить Lampa'), findsNothing);
    current = 0;
    await tapClient('Проверить версию ещё раз');
    expect(find.text('Обновить Lampa'), findsNothing);
    expect(find.text('Установить Lampa'), findsOneWidget);
    await tapClient('Установить Lampa');
    expect(find.text('Стартовый набор NODE01'), findsOneWidget);
    await tester.tap(find.text('Отмена').last);
    await tester.pumpAndSettle();
    expect(deploys, 0);
    await tapClient('Установить Lampa');
    final oldPlugins = find.text('Расширенный интерфейс Lampa');
    await tester.ensureVisible(oldPlugins);
    await tester.tap(oldPlugins);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Установить').last);
    await tester.pumpAndSettle();
    expect(deploys, 1);
    final profile=Json.from(jsonDecode(storage['config']!));
    final overrides=tvOverrides(profile,id);
    expect(localStarter().every((p)=>overrides[p['url']]==true), isTrue);
    expect((profile['plugins'] as List).every((p)=>p['enabled']==false),isTrue);
    expect(find.text('Клиент уже актуален · сборка 11'), findsOneWidget);
    expect(find.text('Установить Lampa'), findsNothing);
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Restore one extension without modifying the second or starting services', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    final a = {...builtin(catalog.first), 'enabled': false};
    final b = builtin(catalog[1]);
    final current = amended(defaults(), {'plugins': [a, b]});
    final storage = <String, String>{'config': jsonEncode(current)};
    bool restarted = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load': return storage[call.arguments['key']] ?? '';
            case 'save': storage[call.arguments['key']] = call.arguments['value']; return true;
            case 'state': return {'ready': true, 'active': true};
            case 'profilePluginHistory': return jsonEncode([{'id':'one','rev':1,'time':1000,'hash':'1234567890123456','bytes':10}]);
            case 'profilePluginSource': return 'older code';
            case 'start': restarted = true; return true;
            default: return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await goServerSection(tester, 'Расширения');
    await tester.pumpAndSettle();
    final target = find.byKey(const ValueKey('extension-menu:built:Крупные подписи'));
    await tester.scrollUntilVisible(target, 300, scrollable: find.byType(Scrollable).first);
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
    await tester.tap(target);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Предыдущая версия'));
    await tester.pumpAndSettle();
    expect(find.text('Редакция № 1'), findsOneWidget);
    await tester.tap(find.text('Редакция № 1'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Вернуть код').last);
    await tester.pumpAndSettle();
    final cfg = jsonDecode(storage['config']!);
    expect(cfg['rev'], 3);
    expect(cfg['plugins'], [{...a, 'source': 'older code'}, b]);
    expect(restarted, false);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Encrypted restore checks the file and waits for confirmation', (tester) async {
    tester.view.physicalSize = const Size(720, 1560);
    tester.view.devicePixelRatio = 2;
    final a = builtin(catalog.first), b = {...builtin(catalog[1]), 'enabled': true};
    final current = amended(defaults(), {'plugins': [a]});
    final storage = <String, String>{'config': jsonEncode(current)};
    bool restarted = false, readBackup = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load': return storage[call.arguments['key']] ?? '';
            case 'save': storage[call.arguments['key']] = call.arguments['value']; return true;
            case 'state': return {'ready': false, 'active': false};
            case 'profileBackupImport':
              readBackup = true;
              return jsonEncode({'format': 'node01-encrypted-profile-1', 'managedParser': false, 'plugins': [b]});
            case 'start': restarted = true; return true;
            default: return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await selectOmniTab(tester, 'cinema');
    await tester.pumpAndSettle();
    await goServerSection(tester,'Резервные копии'); await tester.pumpAndSettle();
    final target = find.text('Восстановить из файла');
    await tester.scrollUntilVisible(target, 400, scrollable: find.byType(Scrollable).first, maxScrolls: 30);
    await tester.ensureVisible(target);
    await tester.pumpAndSettle();
    await tester.tap(target);
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).last, 'test-password-42');
    await tester.tap(find.text('Выбрать файл'));
    await tester.pumpAndSettle();
    expect(readBackup, true);
    expect(jsonDecode(storage['config']!)['plugins'], [a]);
    expect(find.text('Восстановить свою резервную копию?'), findsOneWidget);
    await tester.tap(find.text('Восстановить').last);
    await tester.pumpAndSettle();
    final cfg = jsonDecode(storage['config']!);
    expect(cfg['rev'], 3);
    expect(cfg['plugins'], [b]);
    expect(restarted, false);
    await tester.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('ADB installation keeps scroll and cancel available', (
    tester,
  ) async {
    tester.view.physicalSize = const Size(720, 1280);
    tester.view.devicePixelRatio = 2;
    final result = Completer<Object?>();
    bool busy = false, cancelled = false;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(native, (call) async {
          switch (call.method) {
            case 'load':
              return call.arguments['key'] == 'tvs'
                  ? jsonEncode([
                      {
                        'name': 'TCL',
                        'host': '192.168.0.7',
                        'port': 5555,
                        'id': '0123456789abcdef0123456789abcdef',
                      },
                    ])
                  : '';
            case 'save':
              return true;
            case 'state':
              return {
                'ready': true,
                'active': true,
                'adbBusy': busy,
                'adbStage': 'Передача APK · 25%',
              };
            case 'checkTvClient': return {'status':'absent','current':0,'target':12,'result':'checked'};
            case 'deploy':
              busy = true;
              return result.future;
            case 'cancelAdb':
              cancelled = true;
              busy = false;
              result.completeError(
                PlatformException(code: 'adb', message: 'Операция отменена'),
              );
              return true;
            default:
              return null;
          }
        });
    await tester.pumpWidget(const HomeCinema());
    await tester.pumpAndSettle();
    await openTvManagement(tester);
    final check=find.text('Проверить состояние клиента');
    await tester.scrollUntilVisible(check,180,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(check);await tester.pumpAndSettle();
    await tester.tap(check);await tester.pumpAndSettle();
    final install=find.text('Установить Lampa');
    await tester.scrollUntilVisible(install,180,scrollable:find.byType(Scrollable).first);
    await tester.ensureVisible(install);await tester.pumpAndSettle();
    await tester.tap(install);
    await tester.pumpAndSettle();
    final starter=find.text('Стартовый набор NODE01');
    await tester.ensureVisible(starter);
    await tester.tap(starter);
    await tester.pumpAndSettle();
    await tester.tap(find.text('Установить').last);
    await tester.pump();
    await tester.pump(const Duration(seconds: 1));
    expect(find.textContaining('Передача APK'), findsOneWidget);
    expect(
      find
          .byType(AbsorbPointer)
          .evaluate()
          .where((e) => (e.widget as AbsorbPointer).absorbing),
      isEmpty,
    );
    final scroll = tester.state<ScrollableState>(find.byType(Scrollable).first);
    await tester.drag(find.byType(ListView), const Offset(0, -240));
    await tester.pump(const Duration(milliseconds: 300));
    if (scroll.position.maxScrollExtent > 0) expect(scroll.position.pixels, greaterThan(0));
    await tester.tap(find.text('Отмена'));
    await tester.pumpAndSettle();
    expect(cancelled, true);
    expect(
      find.text('Операция отменена'),
      findsOneWidget,
    ); // explicit single-TV cancellation
    final details=find.byKey(const ValueKey('tv-details'));
    scroll.position.jumpTo(0);await tester.pumpAndSettle();
    for(var i=0;i<8&&details.hitTestable().evaluate().isEmpty;i++){
      await tester.drag(find.byType(ListView).first,const Offset(0,-140));
      await tester.pumpAndSettle();
    }
    expect(details.hitTestable(),findsOneWidget);
    await tester.tap(find.text('Связь и диагностика').hitTestable());await tester.pumpAndSettle();
    final cancelledStatus=find.text('Последняя операция: Операция отменена');
    await tester.scrollUntilVisible(cancelledStatus,140,scrollable:find.byType(Scrollable).first);
    expect(cancelledStatus,findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
