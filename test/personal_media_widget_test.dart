import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/ui/personal_media.dart';
import 'package:homecinema/ui/media_doctor.dart';
import 'package:material_ui/material_ui.dart';

// The file rows are lazily built; a finder can be absent or below the viewport
// after the history/search controls change height. Exercise the same scroll and
// tap path as a real user rather than dispatching a tap to an invisible row.
Future<void> reveal(WidgetTester tester, Finder target, {double direction = 1}) async {
  final scroll = find.byType(CustomScrollView).first;
  for (var attempt = 0; attempt < 12; attempt++) {
    if (target.hitTestable().evaluate().isNotEmpty) return;
    if (target.evaluate().isNotEmpty) {
      await tester.ensureVisible(target);
      await tester.pumpAndSettle();
      if (target.hitTestable().evaluate().isNotEmpty) return;
    }
    await tester.drag(scroll, Offset(0, -160 * direction));
    await tester.pumpAndSettle();
  }
  expect(target.hitTestable(), findsOneWidget);
}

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
    await reveal(tester,file);
    await tester.tap(file);
    await tester.pumpAndSettle();
    expect(calls.last, 'personalMediaOpen');
    final forget = find.text('Отключить папку');
    await reveal(tester,forget,direction:-1);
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
    await reveal(tester,action);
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
  testWidgets('Personal video requires exact selected TV and explicit replacement confirmation', (tester) async {
    final messenger=tester.binding.defaultBinaryMessenger;
    final calls=<String>[];
    const tv='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
    const command='bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
    const result='cccccccccccccccccccccccccccccccc';
    const previous='dddddddddddddddddddddddddddddddd';
    messenger.setMockMethodCallHandler(channel,(call) async {
      calls.add(call.method);
      switch(call.method){
        case 'personalMediaStatus':return {'selected':true,'permission':true};
        case 'personalMediaScan':return {'selected':true,'permission':true,'revision':'media','files':[
          {'id':0,'name':'Local.mp4','mime':'video/mp4','bytes':2000}
        ]};
        case 'personalPlaybackPrepare':
          expect(call.arguments,{'revision':'media','id':0,'tvId':tv});
          return {'status':'ready','commandId':command,'resultId':result,'title':'Local.mp4','bytes':2000,
            'active':{'status':'playing','sessionId':previous}};
        case 'personalPlaybackOffer':
          expect(call.arguments,{'id':tv,'commandId':command,'resultId':result,'replace':previous,'confirmed':true});
          return {'status':'offered','title':'Local.mp4'};
        case 'personalPlaybackStatus':
          if(!(call.arguments as Map).containsKey('commandId'))return {'status':'idle'};
          expect(call.arguments,{'id':tv,'commandId':command});
          return {'status':'playing','title':'Local.mp4','actualHeight':1080,'positionMs':1000,'durationMs':10000,'sessionId':previous};
        case 'personalPlaybackControl':
          final args=call.arguments as Map;expect(args['id'],tv);expect(args['sessionId'],previous);expect(args['operation'],'pause');expect(args['positionMs'],0);
          return {'status':'applied'};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:PersonalMediaScreen(native:channel,tvId:tv,tvName:'TCL')));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Обновить список'));await tester.pumpAndSettle();
    final play=find.byTooltip('Смотреть на ТВ');
    await reveal(tester,play);
    await tester.tap(play);await tester.pumpAndSettle();
    expect(find.text('Заменить просмотр на TCL?'),findsOneWidget);
    expect(find.textContaining('Оставьте телефон и NODE01 включёнными.'),findsOneWidget);
    expect(calls.where((s)=>s=='personalPlaybackOffer'),isEmpty);
    await tester.tap(find.text('Отмена'));await tester.pumpAndSettle();
    expect(calls.where((s)=>s=='personalPlaybackOffer'),isEmpty);
    await reveal(tester,play);
    await tester.tap(play);await tester.pumpAndSettle();
    await tester.tap(find.text('Заменить просмотр'));await tester.pumpAndSettle();
    expect(calls.where((s)=>s=='personalPlaybackOffer').length,1);
    expect(find.text('Команда отправлена'),findsOneWidget);
    await tester.pump(const Duration(seconds:2));await tester.pumpAndSettle();
    expect(find.text('Идёт просмотр'),findsOneWidget);
    expect(find.text('Фактическая высота: 1080p'),findsOneWidget);
    final pause=find.text('Пауза');await reveal(tester,pause,direction:-1);await tester.tap(pause);await tester.pumpAndSettle();
    expect(calls.where((s)=>s=='personalPlaybackControl').length,1);
    expect(find.text('Команда подтверждена'),findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());
    messenger.setMockMethodCallHandler(channel,null);
    expect(tester.takeException(),isNull);
  });

  testWidgets('History is opt-in, local search explicit, resume position and clear confirmed', (tester) async {
    final messenger=tester.binding.defaultBinaryMessenger;
    final calls=<String>[];
    var enabled=false;
    const tv='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',command='bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb',result='cccccccccccccccccccccccccccccccc';
    messenger.setMockMethodCallHandler(channel,(call) async {
      calls.add(call.method);
      switch(call.method){
        case 'personalMediaStatus':return {'selected':true,'permission':true,'historyEnabled':enabled,'historyCount':0};
        case 'personalPlaybackStatus':return {'status':'idle'};
        case 'personalHistoryEnable':
          expect(call.arguments,{'enabled':true,'confirmed':true});enabled=true;
          return {'historyEnabled':true,'historyCount':0};
        case 'personalMediaScan':return {'selected':true,'permission':true,'historyEnabled':enabled,'historyCount':1,
          'revision':'local','files':[
            {'id':0,'name':'My Clip.mp4','mime':'video/mp4','bytes':2500,'resumePositionMs':15000,'resumeDurationMs':60000},
            {'id':1,'name':'Photo.png','mime':'image/png','bytes':200}
          ]};
        case 'personalPlaybackPrepare':
          expect(call.arguments,{'revision':'local','id':0,'tvId':tv});
          return {'status':'ready','commandId':command,'resultId':result,'title':'My Clip.mp4','bytes':2500,'resumePositionMs':15000,'active':{'status':'idle'}};
        case 'personalPlaybackOffer':
          expect(call.arguments,{'id':tv,'commandId':command,'resultId':result,'replace':'','confirmed':true,'positionMs':15000});
          return {'status':'offered','title':'My Clip.mp4'};
        case 'personalHistoryClear':
          expect(call.arguments,{'confirmed':true});
          return {'historyEnabled':true,'historyCount':0};
      }
      return null;
    });
    await tester.pumpWidget(const MaterialApp(home:PersonalMediaScreen(native:channel,tvId:tv,tvName:'TCL')));
    await tester.pumpAndSettle();
    final history=find.text('Продолжать просмотр');
    await tester.ensureVisible(history);await tester.pumpAndSettle();await tester.tap(history);await tester.pumpAndSettle();
    expect(calls.where((s)=>s=='personalHistoryEnable'),isEmpty);
    await tester.tap(find.text('Включить'));await tester.pumpAndSettle();
    expect(calls.where((s)=>s=='personalHistoryEnable').length,1);
    await tester.tap(find.text('Обновить список'));await tester.pumpAndSettle();
    final query=find.byKey(const ValueKey('personalMediaQuery'));
    await tester.ensureVisible(query);await tester.pumpAndSettle();await tester.enterText(query,'clip');
    // Typing does not start external or local search requests.
    expect(calls.where((s)=>s=='personalMediaScan').length,1);
    await tester.testTextInput.receiveAction(TextInputAction.search);await tester.pumpAndSettle();
    expect(find.text('Найдено: 1 из 2'),findsOneWidget);
    expect(find.text('Photo.png'),findsNothing);
    final play=find.byTooltip('Смотреть на ТВ');
    await reveal(tester,play);
    await tester.tap(play);await tester.pumpAndSettle();
    expect(find.text('Продолжить с 0:15'),findsOneWidget);
    await tester.tap(find.text('Продолжить с 0:15'));await tester.pumpAndSettle();
    expect(calls.where((s)=>s=='personalPlaybackOffer').length,1);
    final clear=find.text('Очистить историю');
    await reveal(tester,clear,direction:-1);await tester.tap(clear);await tester.pumpAndSettle();
    expect(calls.where((s)=>s=='personalHistoryClear'),isEmpty);
    await tester.tap(find.text('Очистить'));await tester.pumpAndSettle();
    expect(calls.where((s)=>s=='personalHistoryClear').length,1);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(channel,null);
    expect(tester.takeException(),isNull);
  });

  testWidgets('Current playback opens without media permissions and controls exact online session', (tester) async {
    const tv='11111111111111111111111111111111', command='22222222222222222222222222222222', session='33333333333333333333333333333333';
    final calls=<String>[]; bool paused=false;
    final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel,(call)async{
      calls.add(call.method);
      if(call.method=='personalPlaybackStatus'){
        expect((call.arguments as Map)['id'],tv);
        return {'status':paused?'paused':'playing','kind':'online','quality':2160,'actualHeight':1080,
          'title':'Synthetic clip','commandId':command,'sessionId':session,'durationMs':60000,'positionMs':10000};
      }
      if(call.method=='personalPlaybackControl'){
        expect((call.arguments as Map)['id'],tv);
        expect((call.arguments as Map)['sessionId'],session);
        expect((call.arguments as Map)['operation'],'pause');
        paused=true;return {'status':'applied'};
      }
      fail('Unexpected method: ${call.method}');
    });
    await tester.pumpWidget(const MaterialApp(home:PersonalMediaScreen(native:channel,tvId:tv,tvName:'TCL',playbackOnly:true)));
    await tester.pumpAndSettle();
    expect(find.text('Текущий просмотр'),findsOneWidget);
    expect(find.text('Выбрано: 2160p'),findsOneWidget);
    expect(find.text('Фактическая высота: 1080p'),findsOneWidget);
    expect(find.text('Выбрать папку'),findsNothing);
    await tester.tap(find.text('Пауза'));await tester.pumpAndSettle();
    expect(find.text('Воспроизвести'),findsOneWidget);
    expect(calls.where((s)=>s=='personalPlaybackControl').length,1);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(channel,null);
    expect(tester.takeException(),isNull);
  });

  testWidgets('Current viewing failure shows confirmed stage and reads same session only',(tester)async{
    const tv='11111111111111111111111111111111', command='22222222222222222222222222222222';
    final calls=<MethodCall>[];final messenger=tester.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel,(call)async{
      calls.add(call);
      expect(call.method,'personalPlaybackStatus');expect(call.arguments['id'],tv);
      if(calls.length==1)return {'status':'loading','commandId':command,'kind':'personal','lastStage':'loading','title':'Synthetic file'};
      expect(call.arguments['commandId'],command);
      return {'status':'failed','commandId':command,'kind':'personal','lastStage':'loading','reason':'https://private.invalid/token'};
    });
    await tester.pumpWidget(const MaterialApp(home:PersonalMediaScreen(native:channel,tvId:tv,tvName:'TCL',playbackOnly:true)));
    await tester.pumpAndSettle();
    await tester.pump(const Duration(seconds:2));await tester.pumpAndSettle();
    expect(find.text('Почему не запустилось?'),findsOneWidget);
    expect(find.textContaining('ТВ подтвердил начало загрузки'),findsOneWidget);
    expect(find.textContaining('Точная причина не подтверждена'),findsOneWidget);
    expect(find.textContaining('private.invalid'),findsNothing);
    final action=find.byKey(const ValueKey('playbackIssueAction'));
    await tester.ensureVisible(action);final count=calls.length;
    await tester.tap(action);await tester.pumpAndSettle();
    expect(calls.length,count+1);expect(find.text('Почему не запустилось?'),findsOneWidget);
    await tester.pumpWidget(const SizedBox.shrink());messenger.setMockMethodCallHandler(channel,null);
  });

}
