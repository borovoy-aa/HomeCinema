import 'dart:async';
import 'dart:convert';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:homecinema/domain.dart';
import 'package:homecinema/main.dart';
import 'package:homecinema/omni_navigation.dart';
import 'package:homecinema/ui/online_cinema.dart';
import 'package:homecinema/ui/torrent_cinema.dart';
import 'package:material_ui/material_ui.dart';

const tvId='aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
const secondId='bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
const film='Synthetic fixture';
Finder key(String name)=>find.byKey(ValueKey(name));

class UnifiedFixture {
  final calls=<MethodCall>[];
  final pending=<Completer<void>>[];
  bool hold=false,online=true,parser=true,stopped=false,paused=false, noTv=false, multiple=false, selected=true;
  bool stateAvailable=true;
  String route='home',mode='',notice='';
  Future<void> mount(WidgetTester t,{Size size=const Size(360,800),double scale=1})async{
    t.view.devicePixelRatio=1;t.view.physicalSize=size;
    t.platformDispatcher.textScaleFactorTestValue=scale;
    addTearDown(t.view.resetDevicePixelRatio);addTearDown(t.view.resetPhysicalSize);
    addTearDown(t.platformDispatcher.clearTextScaleFactorTestValue);
    final messenger=t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(native,(call)async{
      calls.add(call);
      switch(call.method){
        case 'load':return switch(call.arguments['key']){
          'tvs'=>jsonEncode(noTv?[]:[{'id':tvId,'name':'Fixture TCL','host':'192.0.2.1','port':5555},
            if(multiple){'id':secondId,'name':'Fixture other','host':'192.0.2.2','port':5555}]),
          'deviceScope'=>selected&&!noTv?jsonEncode({'id':tvId,'global':true}):'',
          'config'=>jsonEncode({...defaults(),'managedParser':true}),
          'navigationRoute'=>jsonEncode({'page':route}),
          'cinemaMode'=>mode,
          _=>'',
        };
        case 'consumeNotificationRoute':return notice.isEmpty?null:notice;
        case 'state':return stateAvailable?{'ready':!stopped,'active':!stopped,'onlineReady':online,'parserReady':parser,
          'indexersEnabled':parser?2:0,'indexersPaused':paused?2:0,'linked.$tvId':true,'seen.$tvId':0,'ack.$tvId':'1:ok'}:null;
        case 'save':
          if(call.arguments['key']=='deviceScope'&&hold){
            final c=Completer<void>();pending.add(c);await c.future;
          }
          return true;
        case 'onlineOwnerSearch':return {'status':'ready','searchId':'online-lease','leaseRemainingMs':120000,
          'items':[{'id':'one','title':'Online fixture','source':'Local','qualities':[720]}]};
        case 'torrentOwnerSearch':return {'status':'ready','searchId':'torrent-lease','leaseRemainingMs':120000,'input':1,
          'items':[{'id':'two','title':'Torrent fixture','source':'Local','bytes':1000}]};
        default:return null;
      }
    });
    addTearDown(()=>messenger.setMockMethodCallHandler(native,null));
    await t.pumpWidget(const HomeCinema());await t.pumpAndSettle();
  }
  Iterable<MethodCall> get searches=>calls.where((m)=>m.method=='torrentOwnerSearch'||m.method=='onlineOwnerSearch');
  int count(String method)=>calls.where((m)=>m.method==method).length;
  int get writes=>calls.where((m)=>m.method=='save'&&m.arguments['key']=='deviceScope').length;
  void complete(){hold=false;for(final c in pending){if(!c.isCompleted){c.complete();}}}
}

Future<void> tapVisible(WidgetTester t,Finder f)async{
  if(f.evaluate().isEmpty){await t.scrollUntilVisible(f,120,scrollable:find.byType(Scrollable).first);}
  await t.ensureVisible(f);await t.pumpAndSettle();
  expect(f.hitTestable(),findsOneWidget);await t.tap(f);await t.pump();
}
Future<void> submit(WidgetTester t)async{await tapVisible(t,key('cinema-primary-action'));}

void main(){
  test('Canonical old home semantic route preserves genuine child origins and unrelated offsets',(){
    expect(omniPageForKey('home'),OmniPage.cinema);
    expect(omniPageForKey('omni:home'),OmniPage.cinema);
    final nav=OmniNavigation();
    expect(nav.current,OmniPage.cinema);
    nav.restore({'page':'sources','path':['home','cinema'],'offsets':{'home':500.0,'televisions':131.0}});
    expect(nav.current,OmniPage.sources);
    expect(nav.back(),isTrue);expect(nav.current,OmniPage.cinema);
    expect(nav.back(),isFalse);
    expect(nav.scrollFor(OmniPage.televisions),131.0);
    expect(nav.snapshot()['page'],'cinema');
  });
  for(final (size,scale) in [(const Size(360,800),1.0),(const Size(320,640),1.3),(const Size(320,640),2.0),(const Size(412,915),2.0)]){
    testWidgets('One root cinema and accessible primary action at $size / $scale',(t)async{
      final f=UnifiedFixture();await f.mount(t,size:size,scale:scale);
      for(final tab in ['cinema','television','streams','settings'])expect(key('omni:$tab').hitTestable(),findsOneWidget);
      expect(key('omni:home'),findsNothing);
      expect(key('page:cinema'),findsOneWidget);
      expect(key('cinema-query'),findsOneWidget);
      expect(key('cinema-mode-online'),findsOneWidget);
      expect(key('cinema-mode-torrent'),findsOneWidget);
      expect(find.text('Найти фильм'),findsNothing);
      expect(find.text('Поиск онлайн'),findsNothing);
      await t.enterText(key('cinema-query'),film);
      if(size.width==360&&scale==1.0){
        expect(key('cinema-primary-action').hitTestable(),findsOneWidget);
      }else{
        await t.scrollUntilVisible(key('cinema-primary-action'),120,scrollable:find.byType(Scrollable).first);
        expect(key('cinema-primary-action').hitTestable(),findsOneWidget);
      }
      expect(t.getSize(key('cinema-primary-action')).height,greaterThanOrEqualTo(48));
      expect(f.searches,isEmpty);expect(t.takeException(),isNull);
      await t.pumpWidget(const SizedBox.shrink());
    });
  }
  testWidgets('One shared title, real online year, mode switch does not search',(t)async{
    final f=UnifiedFixture();await f.mount(t);
    expect(find.byType(OnlineCinemaScreen),findsOneWidget);
    await t.enterText(key('cinema-query'),film);await submit(t);await t.pumpAndSettle();
    expect(f.searches,isEmpty);
    await t.enterText(key('cinema-year'),'2020');await submit(t);await t.pumpAndSettle();
    expect(f.searches,hasLength(1));expect(f.searches.single.method,'onlineOwnerSearch');
    expect(f.searches.single.arguments['query'],film);expect(f.searches.single.arguments['year'],2020);
    expect(f.searches.single.arguments['tvId'],tvId);expect(find.text('Online fixture'),findsOneWidget);
    await tapVisible(t,key('cinema-mode-torrent'));await t.pumpAndSettle();
    expect(find.text(film),findsOneWidget);expect(find.byType(OnlineCinemaScreen,skipOffstage:false),findsNothing);
    expect(f.searches,hasLength(1));expect(f.count('onlineOwnerCancel'),1);
    await submit(t);await t.pumpAndSettle();
    expect(f.searches,hasLength(2));expect(f.searches.last.method,'torrentOwnerSearch');
    expect(f.searches.last.arguments['query'],film);expect(f.searches.last.arguments['tvId'],tvId);
    expect(find.text('Torrent fixture'),findsOneWidget);expect(key('page:cinema'),findsOneWidget);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Missing TV preserves pretyped title through cancel and choice; no automatic search',(t)async{
    final f=UnifiedFixture()..multiple=true..selected=false;await f.mount(t);
    await t.enterText(key('cinema-query'),film);
    await submit(t);await t.pumpAndSettle();
    expect(find.text('Выбрать телевизор'),findsWidgets);
    await t.binding.handlePopRoute();await t.pumpAndSettle();
    expect(f.writes,0);expect(f.searches,isEmpty);expect(find.text(film),findsOneWidget);
    await submit(t);await t.pumpAndSettle();
    await t.tap(find.text('Fixture other'));await t.pumpAndSettle();
    expect(f.writes,1);expect(f.searches,isEmpty);expect(find.text(film),findsOneWidget);
    await tapVisible(t,key('cinema-mode-torrent'));await t.pumpAndSettle();
    await submit(t);await t.pumpAndSettle();
    expect(f.searches.single.arguments['tvId'],secondId);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Sole available mode wins by default; last deliberate only with both available',(t)async{
    final f=UnifiedFixture()..online=false..mode='online';await f.mount(t);
    expect(find.byType(TorrentCinemaScreen),findsOneWidget);
    expect(key('cinema-mode-online'),findsOneWidget);
    expect(find.textContaining('Онлайн недоступен'),findsWidgets);
    expect(f.searches,isEmpty);
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Scope save pending: duplicate then leave/return cannot dispatch old request',(t)async{
    final f=UnifiedFixture()..hold=true;await f.mount(t);
    await tapVisible(t,key('cinema-mode-torrent'));await t.pumpAndSettle();
    await t.enterText(key('cinema-query'),film);await submit(t);
    expect(f.pending,hasLength(1));
    await t.pump(const Duration(milliseconds:90));await t.tap(key('cinema-primary-action'),warnIfMissed:false);await t.pump();
    expect(f.pending,hasLength(1));
    await t.tap(key('omni:settings'));await t.pumpAndSettle();
    await t.tap(key('omni:cinema'));await t.pumpAndSettle();
    f.complete();await t.pumpAndSettle();expect(f.searches,isEmpty);expect(find.text(film),findsOneWidget);
    await submit(t);await t.pumpAndSettle();expect(f.searches,hasLength(1));
    await t.pumpWidget(const SizedBox.shrink());
  });
  testWidgets('Notification legacy home route navigates only and explicit Cinema refocuses shared field',(t)async{
    final f=UnifiedFixture()..route='settings'..notice='home';await f.mount(t);
    expect(key('page:cinema'),findsOneWidget);expect(f.searches,isEmpty);
    await t.tap(key('omni:settings'));await t.pumpAndSettle();
    await t.tap(key('omni:cinema'));await t.pumpAndSettle();
    final field=t.widget<TextField>(key('cinema-query'));
    expect(field.focusNode?.hasFocus,isTrue);expect(f.searches,isEmpty);
    await t.pumpWidget(const SizedBox.shrink());
  });
}
