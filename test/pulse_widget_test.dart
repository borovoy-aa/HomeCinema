import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/pulse.dart';

void main() {
  testWidgets('Pulse reads only on open or refresh and filters evidence', (tester) async {
    tester.view.physicalSize=const Size(720,1560);
    tester.view.devicePixelRatio=2;
    int reads=0;
    await tester.pumpWidget(MaterialApp(home:Scaffold(body:NodePulseSheet(load:() async {
      reads++;
      return {'available':true,'at':1700000000100,'observations':2,'warnings':1,'errors':1,
        'sourceCut':false,'rowsCut':false,'events':[
          {'at':1700000000000,'slot':1,'category':'playback','level':1,'title':'Буферизация','detail':'Завершено за 3 с'},
          {'at':1700000000001,'slot':0,'category':'search','level':2,'title':'Ошибка запроса Prowlarr','detail':'10 мс'}
        ]};
    }))));
    await tester.pumpAndSettle();
    expect(reads,1);expect(find.text('Буферизация'),findsOneWidget);
    // The filter strip scrolls horizontally on narrow phones.
    await tester.ensureVisible(find.text('Поиск'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Поиск'));
    await tester.pumpAndSettle();
    expect(find.text('Ошибка запроса Prowlarr'),findsOneWidget);expect(find.text('Буферизация'),findsNothing);
    await tester.pump(const Duration(seconds:60));expect(reads,1);
    await tester.tap(find.byTooltip('Обновить Pulse'));await tester.pumpAndSettle();expect(reads,2);
    expect(tester.takeException(),isNull);
    await tester.pumpWidget(const SizedBox.shrink());
  });
}
