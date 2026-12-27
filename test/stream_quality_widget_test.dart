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
  testWidgets('Direct online does not present phone LAN or unknown bitrate as measured',(tester)async{
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:StreamQuality(report:{
      'direction':'source_to_tv','method':'player_payload','status':'unknown','samples':3,'measuredMbps':8,'recommendedMbps':5.6,'ageMs':1000,
    }))));
    expect(find.textContaining('Источник → ТВ'),findsOneWidget);
    expect(find.textContaining('Телефон → ТВ'),findsNothing);
    expect(find.textContaining('Битрейт варианта: Не измерено'),findsOneWidget);
    expect(find.textContaining('HLS-фрагменты'),findsOneWidget);
  });
  testWidgets('Online finding distinguishes declared average, peak and calculated buffer',(tester)async{
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:StreamQuality(report:{
      'direction':'source_to_tv','status':'within_estimate','samples':3,'measuredMbps':8,'recommendedMbps':5.6,
      'bitrateBasis':'declared_hls_average','bitrateMbps':4,'declaredPeakMbps':10,'peakRisk':true,
      'observedForwardBufferMs':12500,'bufferEstimateBytes':10000000,'bufferEstimateSeconds':20,'bufferApplied':false,
    }))));
    expect(find.textContaining('4.0 Мбит/с'),findsOneWidget);
    expect(find.textContaining('10.0 Мбит/с'),findsOneWidget);
    expect(find.textContaining('пиковый битрейт выше'),findsOneWidget);
    expect(find.textContaining('12.5 с (по данным плеера)'),findsOneWidget);
    expect(find.textContaining('Расчёт, не объём памяти плеера'),findsOneWidget);
    expect(find.textContaining('По среднему битрейту есть запас'),findsNothing);
    await tester.pumpWidget(const MaterialApp(home:Scaffold(body:PlaybackTimingCard(online:true,timing:{'advice':'lower'}))));
    expect(find.textContaining('более низкое качество'),findsOneWidget);
    expect(find.textContaining('другой файл'),findsNothing);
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
