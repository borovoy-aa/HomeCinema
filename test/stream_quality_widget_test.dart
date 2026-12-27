import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:homecinema/ui/stream_quality.dart';

void main(){
  testWidgets('Native useful-rate estimate distinguishes incomplete from actual risk',(tester)async{
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:StreamQuality(report:{
      'status':'unknown','bitrateMbps':65,'samples':1,
    }))));
    expect(find.textContaining('1 из 3 измерений'),findsOneWidget);
    expect(find.textContaining('Ориентир с запасом'),findsNothing);
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:StreamQuality(report:{
      'status':'risk','bitrateMbps':65,'samples':3,'measuredMbps':35,'recommendedMbps':24.5,'ageMs':2000,
    }))));
    expect(find.textContaining('35.0 Мбит/с'),findsOneWidget);
    expect(find.textContaining('24.5 Мбит/с'),findsOneWidget);
    expect(find.textContaining('просмотр не блокируется'),findsOneWidget);
    expect(tester.takeException(),isNull);
  });
  testWidgets('Native timing reports stops only when observed and does not promise buffer size',(tester)async{
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:PlaybackTimingCard(timing:{
      'firstFrameMs':2200,'stallCount':2,'stallMs':3500,'advice':'lower','buffering':true,
    }))));
    expect(find.textContaining('2.2 с'),findsOneWidget);
    expect(find.textContaining('Остановки: 2 · 3.5 с'),findsOneWidget);
    expect(find.textContaining('другой файл'),findsOneWidget);
    expect(find.textContaining('Размер буфера не сообщается'),findsOneWidget);
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:PlaybackTimingCard(timing:{
      'firstFrameMs':2200,'stallCount':2,'stallMs':3500,'advice':'stable',
    }))));
    expect(find.textContaining('Последние две минуты'),findsOneWidget);
    expect(find.textContaining('другой файл'),findsNothing);
    expect(tester.takeException(),isNull);
  });
}
