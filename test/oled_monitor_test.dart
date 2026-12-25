import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/oled_monitor.dart';
import 'package:homecinema/telemetry_view.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets('OLED monitor displays all telemetry without scrolling across constrained sizes',
      (tester) async {
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.resetPhysicalSize);
    addTearDown(tester.view.resetDevicePixelRatio);

    const metrics = {
      'appCpu': 2.3, 'appRssMb': 685, 'ramFreeMb': 2281,
      'batteryTemp': 33.0, 'batteryPercent': 88, 'rxMbps': 4.5, 'txMbps': 0.9,
    };
    const labels = [
      'CPU NODE01', 'RAM NODE01 · RSS', 'RAM свободно',
      'Температура батареи', 'Заряд батареи', 'Сеть телефона · Мбит/с',
    ];
    for (final size in [const Size(360, 640), const Size(320, 420),
      const Size(640, 320)]) {
      tester.view.physicalSize = size;
      await tester.pumpWidget(MaterialApp(
        builder: (context, child) => MediaQuery(
          data: MediaQuery.of(context).copyWith(textScaler: const TextScaler.linear(1.5)),
          child: child!,
        ),
        home: NodeOledMonitor(
          metrics: metrics, fresh: true, status: 'Сервер доступен',
          dimmed: true, keepAwake: false, onKeepAwake: (_) {}, onClose: () {},
          shift: 3,
          history:const [LoadPoint(0,2,685,4,1),LoadPoint(15000,3,689,5,2)],
        ),
      ));
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      expect(find.byType(Scrollable), findsNothing);
      if(size.height>=640){
        expect(find.byKey(const ValueKey('oled-cpu-history')),findsOneWidget);
        expect(find.byKey(const ValueKey('oled-net-history')),findsOneWidget);
      }
      final screen = Offset.zero & size;
      for (final label in labels) {
        final finder = find.text(label);
        expect(finder, findsOneWidget);
        final bounds = tester.getRect(finder);
        expect(screen.contains(bounds.topLeft), isTrue, reason: label);
        // Bounds can touch the viewport right or bottom; contains excludes these edges.
        expect(screen.contains(bounds.bottomRight - const Offset(.5, .5)), isTrue, reason: label);
      }
      expect(find.text('2.3 %'), findsOneWidget);
      expect(find.text('685 МБ'), findsOneWidget);
      expect(find.byTooltip('Закрыть монитор').hitTestable(), findsOneWidget);
      expect(find.byType(Switch).hitTestable(), findsOneWidget);
    }
  });

  testWidgets('OLED shows stale values as unavailable and holds only on request',
      (tester) async {
    bool? hold;
    bool closed = false;
    await tester.pumpWidget(MaterialApp(home: NodeOledMonitor(
      metrics: const {'appCpu': 99, 'appRssMb': 999},
      fresh: false, status: 'Нет свежих данных', dimmed: false, keepAwake: false,
      onKeepAwake: (enabled) => hold = enabled, onClose: () => closed = true,
      shift: 0,
    )));
    await tester.pumpAndSettle();
    expect(find.text('Ожидаем свежий замер'), findsOneWidget);
    expect(find.text('99.0 %'), findsNothing);
    expect(find.text('999 МБ'), findsNothing);
    expect(find.text('—'), findsWidgets);
    expect(hold, isNull);
    await tester.tap(find.byType(Switch));
    await tester.pumpAndSettle();
    expect(hold, true);
    await tester.tap(find.byTooltip('Закрыть монитор'));
    expect(closed, isTrue);
  });
}
