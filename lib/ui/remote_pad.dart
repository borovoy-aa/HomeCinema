import 'dart:async';
import 'dart:collection';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'components.dart';

class _Press {
  _Press(this.key):watch=Stopwatch()..start();
  final String key;
  final Stopwatch watch;
}

/// Foreground-only ordered key queue for a saved TV. No whole-screen busy
/// lock while a key is awaiting its ADB completion frame.
class RemotePad extends StatefulWidget {
  const RemotePad({super.key,required this.native,required this.id,
    required this.enabled,required this.openStorage,required this.openApps});
  final MethodChannel native;
  final String id;
  final bool enabled;
  final VoidCallback? openStorage,openApps;
  @override State<RemotePad> createState()=>_RemotePadState();
}
class _RemotePadState extends State<RemotePad> with WidgetsBindingObserver {
  static const _maxWaiting=4,_maxAgeMs=2000;
  final _queue=Queue<_Press>();
  bool _sending=false,_foreground=true;
  int _generation=0,_discarded=0;
  String? _session;
  String _status='Готов к отправке. Первая команда устанавливает связь.';
  @override void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);
  }
  @override void dispose(){
    WidgetsBinding.instance.removeObserver(this);_reset();super.dispose();
  }
  @override void didUpdateWidget(covariant RemotePad oldWidget){
    super.didUpdateWidget(oldWidget);
    if(oldWidget.id!=widget.id){_reset();_status='Выбран другой ТВ; связь будет открыта заново.';}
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
    _generation++;_queue.clear();
    final token=_session;_session=null;_close(token);
    // An in-flight call may still be finishing. Its generation no longer
    // owns the screen; do not dispatch a new command until that Future settles.
  }
  bool _current(int generation)=>mounted&&_foreground&&_generation==generation;
  void _enqueue(String key){
    if(!_foreground||!widget.enabled)return;
    if(_queue.length>=_maxWaiting){
      setState(()=>_discarded++);return;
    }
    setState((){
      if(!_sending&&_queue.isEmpty)_discarded=0;
      _queue.add(_Press(key));_status='Кнопка принята';
    });
    if(!_sending)unawaited(_drain());
  }
  Future<void> _drain() async {
    if(_sending||!mounted)return;
    final generation=_generation;
    setState(()=>_sending=true);
    try{
      while(_queue.isNotEmpty&&_current(generation)&&widget.enabled){
        final press=_queue.removeFirst();
        if(press.watch.elapsedMilliseconds>_maxAgeMs){setState(()=>_discarded++);continue;}
        if(_session==null){
          final token=await widget.native.invokeMethod<String>('tvRemoteOpen',{'id':widget.id});
          if(token==null||token.isEmpty)throw const FormatException();
          if(!_current(generation)){_close(token);return;}
          _session=token;
          if(press.watch.elapsedMilliseconds>_maxAgeMs){setState(()=>_discarded++);continue;}
        }
        if(!_current(generation))return;
        final answer=await widget.native.invokeMapMethod<String,dynamic>('tvKey',
          {'id':widget.id,'key':press.key,'session':_session}).timeout(const Duration(seconds:10));
        if(!_current(generation))return;
        if(answer?['sent']!=true)throw const FormatException();
        final raw=answer?['commandMs'],open=answer?['connectMs'];
        final command=raw is num&&raw>=0?raw.toInt():null;
        final connection=open is num&&open>=0?open.toInt():null;
        final warm=answer?['warm']==true;
        setState((){
          _status='Ответ ADB · ${press.watch.elapsedMilliseconds} мс'
            '${warm?' · связь повторно':connection!=null?' · подключение $connection мс':''}'
            '${command!=null?' · команда $command мс':''}';
        });
      }
    }on PlatformException catch(e){
      if(_current(generation))setState((){
        _discarded+=_queue.length;_queue.clear();
        _status='${e.message??'ТВ не подтвердил кнопку'} · повтор не отправлен';
        final token=_session;_session=null;_close(token);
      });
    }catch(_){
      if(_current(generation))setState((){
        _discarded+=_queue.length;_queue.clear();
        _status='Нет подтверждения ADB. Повтор не отправлен.';
        final token=_session;_session=null;_close(token);
      });
    }finally{
      if(mounted){
        setState(()=>_sending=false);
        // Commands added after returning from background belong to the new lease.
        if(_queue.isNotEmpty&&_foreground&&widget.enabled)unawaited(_drain());
      }
    }
  }
  bool get _canSettings=>widget.enabled&&!_sending&&_queue.isEmpty&&_foreground;
  Widget _key(String label,IconData icon,String key)=>SizedBox(
    width:MediaQuery.sizeOf(context).width<340?76:86,
    child:OutlinedButton(
      onPressed:widget.enabled&&_foreground?()=>_enqueue(key):null,
      style:OutlinedButton.styleFrom(padding:const EdgeInsets.symmetric(vertical:12,horizontal:4)),
      child:Column(mainAxisSize:MainAxisSize.min,children:[
        Icon(icon,size:27),const SizedBox(height:5),Text(label,textAlign:TextAlign.center,
          style:const TextStyle(fontSize:11)),
      ]),
    ),
  );
  @override Widget build(BuildContext context)=>Column(children:[
    nodeCard([
      nodeSection(Icons.settings_remote,'Навигация'),
      const SizedBox(height:12),
      Center(child:_key('Вверх',Icons.keyboard_arrow_up,'UP')),
      Wrap(alignment:WrapAlignment.center,spacing:6,runSpacing:6,children:[
        _key('Влево',Icons.keyboard_arrow_left,'LEFT'),_key('OK',Icons.circle_outlined,'OK'),
        _key('Вправо',Icons.keyboard_arrow_right,'RIGHT'),
      ]),
      Center(child:_key('Вниз',Icons.keyboard_arrow_down,'DOWN')),
      const SizedBox(height:10),
      Wrap(alignment:WrapAlignment.center,spacing:6,runSpacing:6,children:[
        _key('Назад',Icons.arrow_back,'BACK'),_key('Домой',Icons.home_outlined,'HOME'),
      ]),
      nodeNote(_sending?'Отправляем · в очереди ${_queue.length}':_status),
      if(_discarded>0)nodeNote('Не отправлено устаревших / лишних нажатий: $_discarded'),
      nodeNote('Ответ ADB не измеряет задержку отрисовки ТВ.'),
    ],focus:true),
    nodeCard([
      nodeSection(Icons.volume_up,'Звук и просмотр'),
      const SizedBox(height:8),
      Wrap(alignment:WrapAlignment.center,spacing:6,runSpacing:6,children:[
        _key('Громче',Icons.volume_up,'VOLUME_UP'),_key('Тише',Icons.volume_down,'VOLUME_DOWN'),
        _key('Без звука',Icons.volume_off,'MUTE'),_key('Пауза',Icons.play_arrow,'PLAY_PAUSE'),
      ]),
      nodeNote('Одна связь с сохранённым ТВ, не более четырёх ожидающих нажатий. После закрытия или паузы очередь отменяется.'),
      TextButton.icon(onPressed:_canSettings?widget.openStorage:null,
        icon:const Icon(Icons.open_in_new),label:const Text('Открыть настройки хранилища на ТВ')),
      TextButton.icon(onPressed:_canSettings?widget.openApps:null,
        icon:const Icon(Icons.open_in_new),label:const Text('Открыть список приложений на ТВ')),
    ]),
  ]);
}
