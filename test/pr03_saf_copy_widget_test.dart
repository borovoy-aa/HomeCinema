import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/personal_media.dart';
import 'package:material_ui/material_ui.dart';
import 'personal_media_widget_test.dart' show reveal;

void main() {
  const channel = MethodChannel('node01/test/saf-copy');
  for (final scale in [1.0, 1.3]) {
    testWidgets('selected SAF video has a distinct explicitly confirmed stored-copy action at $scale', (tester) async {
      tester.view.physicalSize=const Size(360,800);
      tester.view.devicePixelRatio=1;
      tester.platformDispatcher.textScaleFactorTestValue=scale;
      addTearDown(tester.view.resetPhysicalSize);
      addTearDown(tester.view.resetDevicePixelRatio);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      final calls=<MethodCall>[];
      final messenger=tester.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(channel,(call) async {
        calls.add(call);
        switch(call.method) {
          case 'personalMediaStatus': return {'selected':true,'permission':true};
          case 'personalMediaScan': return {'selected':true,'permission':true,'revision':'snapshot','files':[
            {'id':0,'name':'Local fixture.mp4','mime':'video/mp4','bytes':1048576},
            {'id':1,'name':'Audio.mp3','mime':'audio/mpeg','bytes':1048576},
          ]};
          case 'personalPlaybackStatus': return {'status':'idle'};
          case 'personalMediaOfferToTv': return {'status':'offered'};
        }
        return null;
      });
      addTearDown(()=>messenger.setMockMethodCallHandler(channel,null));
      await tester.pumpWidget(const MaterialApp(home:PersonalMediaScreen(native:channel,tvId:'0123456789abcdef0123456789abcdef',tvName:'Лаб ТВ')));
      await tester.pumpAndSettle();
      await tester.tap(find.text('Обновить список'));
      await tester.pumpAndSettle();
      final copy=find.text('Сохранить на ТВ');
      await reveal(tester,copy);
      expect(copy,findsOneWidget);
      await tester.tap(copy);
      await tester.pumpAndSettle();
      expect(find.text('Сохранить на Лаб ТВ?'),findsOneWidget);
      expect(find.textContaining('1.0 МБ'),findsWidgets);
      expect(calls.where((c)=>c.method=='personalMediaOfferToTv'),isEmpty);
      await tester.tap(find.text('Отмена'));
      await tester.pumpAndSettle();
      expect(calls.where((c)=>c.method=='personalMediaOfferToTv'),isEmpty);
      await reveal(tester,copy);
      await tester.tap(copy);
      await tester.pumpAndSettle();
      await tester.tap(find.text('Предложить файл'));
      await tester.pumpAndSettle();
      final offers=calls.where((c)=>c.method=='personalMediaOfferToTv').toList();
      expect(offers.length,1);
      expect(offers.single.arguments,{'revision':'snapshot','id':0,'tvId':'0123456789abcdef0123456789abcdef','confirmed':true});
      expect(calls.where((c)=>c.method=='personalPlaybackPrepare'),isEmpty);
      expect(find.textContaining('подтвержд'),findsWidgets);
    });
  }
}
