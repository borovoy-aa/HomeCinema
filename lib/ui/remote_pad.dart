import 'dart:async';
import 'dart:collection';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import '../palette.dart';

class _Press {
  _Press(this.key,{this.hold=0}):watch=Stopwatch()..start();
  final String key;
  final int hold;
  final Stopwatch watch;
}

/// Foreground-only ordered key queue for a saved TV. No whole-screen busy
/// lock while a key is awaiting its ADB completion frame.
class RemotePad extends StatefulWidget {
  const RemotePad({super.key,required this.native,required this.id,
    required this.enabled,required this.openStorage,required this.openApps,this.onMeasured});
  final MethodChannel native;
  final String id;
  final bool enabled;
  final VoidCallback? openStorage,openApps;
  final void Function(Map<String,int>)? onMeasured;
  @override State<RemotePad> createState()=>_RemotePadState();
}
class _RemotePadState extends State<RemotePad> with WidgetsBindingObserver {
  static const _maxWaiting=4,_maxAgeMs=2000;
  static const _repeatable={'UP','DOWN','LEFT','RIGHT'};
  Timer? _holdTimer;
  int _holdSerial=0,_holdId=0;
  final _queue=Queue<_Press>();
  final _feedback=ValueNotifier<int>(0);
  void _changed(){if(mounted)_feedback.value++;}
  bool _sending=false,_foreground=true;
  int _generation=0,_discarded=0;
  String? _session;
  String _status='Готов к отправке. Первая команда устанавливает связь.';
  @override void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);
  }
  @override void dispose(){
    WidgetsBinding.instance.removeObserver(this);_reset();_feedback.dispose();super.dispose();
  }
  @override void didUpdateWidget(covariant RemotePad oldWidget){
    super.didUpdateWidget(oldWidget);
    if(oldWidget.id!=widget.id||oldWidget.enabled&&!widget.enabled){_reset();_status=oldWidget.id!=widget.id?'Выбран другой ТВ; связь будет открыта заново.':'Пульт недоступен. Очередь отменена.';}
  }
  @override void didChangeAppLifecycleState(AppLifecycleState state){
    if(state==AppLifecycleState.resumed){
      if(mounted)setState(()=>_foreground=true);
    }else{
      _reset();
      if(mounted)setState((){
        _foreground=false;_status='Пульт приостановлен. Команды из очереди отменены.';
      });
    }
  }
  void _close(String? token){
    if(token!=null)unawaited(widget.native.invokeMethod('tvRemoteClose',{'session':token}).then<void>((_){}).catchError((_){}));
  }
  void _reset(){
    _stopHold();_generation++;_queue.clear();
    final token=_session;_session=null;_close(token);
    // An in-flight call may still be finishing. Its generation no longer
    // owns the screen; do not dispatch a new command until that Future settles.
  }
  bool _current(int generation)=>mounted&&_foreground&&_generation==generation;
  void _enqueue(String key,{int hold=0}){
    if(!_foreground||!widget.enabled)return;
    if(_queue.length>=_maxWaiting){
      _discarded++;_changed();return;
    }
    if(!_sending&&_queue.isEmpty)_discarded=0;
    _queue.add(_Press(key,hold:hold));_status='Кнопка принята';_changed();
    if(!_sending)unawaited(_drain());
  }
  void _startHold(String key){
    if(!_repeatable.contains(key)||!_foreground||!widget.enabled)return;
    _stopHold();
    final hold=++_holdSerial;
    _holdId=hold;
    _enqueue(key,hold:hold);
    // Short press is still onPressed. Only the long-press gesture starts
    // repeats, and only navigation keys repeat. Never queue a backlog of
    // repeats while the transport is slow; one in-flight repeat may finish.
    _holdTimer=Timer.periodic(const Duration(milliseconds:140),(_){
      if(!mounted||_holdId!=hold||!_foreground||!widget.enabled){_stopHold();return;}
      if(!_sending&&_queue.isEmpty)_enqueue(key,hold:hold);
    });
  }
  void _stopHold(){
    _holdTimer?.cancel();_holdTimer=null;
    final hold=_holdId;_holdId=0;
    if(hold!=0)_queue.removeWhere((press)=>press.hold==hold);
  }
  Future<void> _drain() async {
    if(_sending||!mounted)return;
    final generation=_generation;
    _sending=true;_changed();
    try{
      while(_queue.isNotEmpty&&_current(generation)&&widget.enabled){
        final press=_queue.removeFirst();
        if(press.watch.elapsedMilliseconds>_maxAgeMs){_discarded++;_changed();continue;}
        if(_session==null){
          final token=await widget.native.invokeMethod<String>('tvRemoteOpen',{'id':widget.id});
          if(token==null||token.isEmpty)throw const FormatException();
          if(!_current(generation)){_close(token);return;}
          _session=token;
          if(press.watch.elapsedMilliseconds>_maxAgeMs){_discarded++;_changed();continue;}
        }
        if(!_current(generation))return;
        final dispatchMs=press.watch.elapsedMilliseconds;
        final answer=await widget.native.invokeMapMethod<String,dynamic>('tvKey',
          {'id':widget.id,'key':press.key,'session':_session}).timeout(const Duration(seconds:10));
        if(!_current(generation))return;
        if(answer?['sent']!=true)throw const FormatException();
        final raw=answer?['commandMs'],open=answer?['connectMs'];
        final command=raw is num&&raw>=0?raw.toInt():null;
        final connection=open is num&&open>=0?open.toInt():null;
        final warm=answer?['warm']==true;
        final totalMs=press.watch.elapsedMilliseconds, sessionMs=answer?['elapsedMs'];
        final workerMs=answer?['workerQueueMs'],nativeDispatch=answer?['nativeDispatchMs'];
        // Explicit benchmark opt-in; exclude cold connect, hold/repeats and
        // different keys. ADB completion is not proof of visible TV action.
        if(warm&&press.key=='DOWN'&&press.hold==0&&command!=null&&sessionMs is int&&sessionMs>=command&&workerMs is int&&nativeDispatch is int&&nativeDispatch>=workerMs&&widget.onMeasured!=null){
          widget.onMeasured!({'clientMs':totalMs,'queueMs':dispatchMs,
            'invokeMs':totalMs-dispatchMs,'workerQueueMs':workerMs,'nativeDispatchMs':nativeDispatch,'sessionMs':sessionMs,'adbMs':command});
        }
        _status='Ответ ADB · ${press.watch.elapsedMilliseconds} мс'
            '${warm?' · связь повторно':connection!=null?' · подключение $connection мс':''}'
            '${command!=null?' · команда $command мс':''}';
        _changed();
      }
    }on PlatformException catch(e){
      if(_current(generation)){
        _stopHold();_discarded+=_queue.length;_queue.clear();
        _status='${e.message??'ТВ не подтвердил кнопку'} · повтор не отправлен';
        final token=_session;_session=null;_close(token);_changed();
      }
    }catch(_){
      if(_current(generation)){
        _stopHold();_discarded+=_queue.length;_queue.clear();
        _status='Нет подтверждения ADB. Повтор не отправлен. Проверьте связь с ТВ.';
        final token=_session;_session=null;_close(token);_changed();
      }
    }finally{
      if(mounted){
        _sending=false;_changed();
        // Commands added after returning from background belong to the new lease.
        if(_queue.isNotEmpty&&_foreground&&widget.enabled)unawaited(_drain());
      }
    }
  }
  bool get _canSettings=>widget.enabled&&!_sending&&_queue.isEmpty&&_foreground;

  Widget _key(String label,IconData icon,String key,double width,double height,
      {bool primary=false})=>SizedBox(
    width:width,height:height,
    child: Semantics(
      button:true,
      child: Listener(
        onPointerUp:(_)=>_stopHold(),
        onPointerCancel:(_)=>_stopHold(),
        child: FilledButton(
        key:ValueKey('remote-key:$key'),
        onPressed:widget.enabled&&_foreground?()=>_enqueue(key):null,
        onLongPress:widget.enabled&&_foreground&&_repeatable.contains(key)?()=>_startHold(key):null,
        style:FilledButton.styleFrom(
          padding:const EdgeInsets.symmetric(horizontal:3,vertical:2),
          backgroundColor:primary?accent:chartBackground,
          foregroundColor:primary?const Color(0xff11162a):ink,
          shape:RoundedRectangleBorder(borderRadius:BorderRadius.circular(primary?32:17),
            side:BorderSide(color:primary?accent:edge)),
        ),
        child:Column(mainAxisAlignment:MainAxisAlignment.center,children:[
          Icon(icon,size:height>57?26:21),
          if(height>57) const SizedBox(height:3),
          Flexible(child:Text(label,textAlign:TextAlign.center,maxLines:1,
            overflow:TextOverflow.ellipsis,style:const TextStyle(fontSize:11))),
        ]),
      )),
    ),
  );

  Widget _statusView()=>ValueListenableBuilder<int>(
    valueListenable:_feedback,
    builder:(context,_,__) {
      final status=_sending?'Отправляем · в очереди ${_queue.length}':_status;
      return Container(
        key:const ValueKey('remote-status'),
        padding:const EdgeInsets.symmetric(horizontal:10,vertical:8),
        height:76,
        decoration:BoxDecoration(color:chartBackground,border:Border.all(color:edge),
          borderRadius:BorderRadius.circular(14)),
        child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
          SizedBox(height:36,child:Row(children:[
            Icon(_sending?Icons.sync:Icons.info_outline,size:16,color:accent),
            const SizedBox(width:6),
            Expanded(child:Tooltip(message:status,child:Semantics(liveRegion:true,
              child:Text(status,maxLines:2,overflow:TextOverflow.ellipsis,
                style:const TextStyle(color:ink,fontSize:12))))),
          ])),
          SizedBox(height:17,child:_discarded>0
            ? Text('Не отправлено устаревших / лишних нажатий: $_discarded',
                maxLines:1,overflow:TextOverflow.ellipsis,style:const TextStyle(color:Colors.amber,fontSize:11))
            : const Text('Ответ ADB не измеряет задержку отрисовки ТВ.',
                maxLines:1,overflow:TextOverflow.ellipsis,style:TextStyle(color:dim,fontSize:11))),
        ]),
      );
    },
  );

  Widget _more()=>ValueListenableBuilder<int>(
    valueListenable:_feedback,builder:(context,_,__)=>PopupMenuButton<String>(
      tooltip:'Дополнительные действия',
      enabled:_canSettings&&(widget.openStorage!=null||widget.openApps!=null),
      onSelected:(value){
        if(value=='storage') widget.openStorage?.call();
        else if(value=='apps') widget.openApps?.call();
      },
      itemBuilder:(_)=>[
        if(widget.openStorage!=null)
          const PopupMenuItem(value:'storage',child:Text('Открыть настройки хранилища на ТВ')),
        if(widget.openApps!=null)
          const PopupMenuItem(value:'apps',child:Text('Открыть список приложений на ТВ')),
      ],
    ),
  );

  @override Widget build(BuildContext context)=>widget.onMeasured!=null?Center(child:Padding(
    padding:const EdgeInsets.all(16),child:Column(mainAxisSize:MainAxisSize.min,children:[
      _statusView(),const SizedBox(height:16),
      FilledButton.icon(key:const ValueKey("remote-key:DOWN"),onPressed:widget.enabled&&_foreground?()=>_enqueue("DOWN"):null,
        icon:const Icon(Icons.keyboard_arrow_down),label:const Text("Вниз")),
    ]))):LayoutBuilder(
    builder:(context,layout){
      // Bounded remote route: no scrolling or layout changes on a key press.
      // Use side-by-side groups on wide/short screens and keep 48dp targets.
      final wide=layout.maxWidth>=500&&layout.maxHeight<520;
      final panelWidth=(wide?layout.maxWidth/2-18:layout.maxWidth-24).clamp(144.0,390.0).toDouble();
      final compact=layout.maxHeight<530;
      final gap=compact?5.0:9.0;
      final keyHeight=compact?51.0:64.0;
      final width=((panelWidth-2*gap)/3).clamp(48.0,100.0).toDouble();
      Widget button(String label,IconData icon,String key,{bool primary=false})=>
          _key(label,icon,key,width,keyHeight,primary:primary);
      Widget row(List<Widget> children)=>Row(mainAxisAlignment:MainAxisAlignment.center,
        children:[for(var i=0;i<children.length;i++)...[if(i!=0) SizedBox(width:gap),children[i]]]);
      final navigation=Column(mainAxisSize:MainAxisSize.min,children:[
        row([button('Вверх',Icons.keyboard_arrow_up,'UP')]),
        SizedBox(height:gap),
        row([button('Влево',Icons.keyboard_arrow_left,'LEFT'),
             button('OK',Icons.circle_outlined,'OK',primary:true),
             button('Вправо',Icons.keyboard_arrow_right,'RIGHT')]),
        SizedBox(height:gap),
        row([button('Вниз',Icons.keyboard_arrow_down,'DOWN')]),
      ]);
      final playback=Column(mainAxisSize:MainAxisSize.min,children:[
        row([button('Назад',Icons.arrow_back,'BACK'),button('Домой',Icons.home_outlined,'HOME'),
             button('Пауза',Icons.play_arrow,'PLAY_PAUSE')]),
        SizedBox(height:gap),
        row([button('Тише',Icons.volume_down,'VOLUME_DOWN'),
             button('Без звука',Icons.volume_off,'MUTE'),button('Громче',Icons.volume_up,'VOLUME_UP')]),
      ]);
      return Padding(
        padding:EdgeInsets.symmetric(horizontal:12,vertical:compact?2:8),
        child:Center(child:ConstrainedBox(
          constraints:const BoxConstraints(maxWidth:780),
          child:Column(mainAxisSize:MainAxisSize.min,children:[
            Row(children:[
              const Expanded(child:Text('Клавиши',style:TextStyle(
                fontSize:16,fontWeight:FontWeight.w700,color:ink))),
              _more(),
            ]),
            if(wide)
              Row(mainAxisAlignment:MainAxisAlignment.spaceEvenly,children:[
                navigation,playback,
              ])
            else ...[
              navigation,
              SizedBox(height:gap*2),
              playback,
            ],
            SizedBox(height:gap),
            _statusView(),
          ]),
        )),
      );
    },
  );
}
