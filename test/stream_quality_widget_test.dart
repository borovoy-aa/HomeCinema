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
}
