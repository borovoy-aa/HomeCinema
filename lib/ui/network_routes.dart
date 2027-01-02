import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import '../palette.dart';
import 'components.dart';
import 'root_compatibility.dart';
import 'scoped_proxy.dart';
import 'embedded_byedpi.dart';

class _Observation {
  const _Observation(this.report,this.stamp,this.at,this.elapsed);
  final Map<String,dynamic> report;
  final int stamp,elapsed;
  final DateTime at;
  String get time => [at.hour,at.minute,at.second].map((v)=>v.toString().padLeft(2,'0')).join(':');
  List<Map> get rows=>(report['rows'] as List? ?? const []).whereType<Map>().toList();
}

/// Settings entry: search first; neutral connectivity checks are optional details.
class NetworkRoutesScreen extends StatelessWidget {
  const NetworkRoutesScreen({super.key,required this.native,this.onOpenSources,this.cinemaEntry=false,this.returnToViewing=false,this.priorFilmSearchFailed=false});
  final MethodChannel native;
  final VoidCallback? onOpenSources;
  final bool cinemaEntry,returnToViewing,priorFilmSearchFailed;
  @override Widget build(BuildContext context)=>ScopedProxyScreen(
    native:native,networkEntry:true,onOpenSources:onOpenSources,cinemaEntry:cinemaEntry,returnToViewing:returnToViewing,
    priorFilmSearchFailed:priorFilmSearchFailed,
    openDetails:(ctx)=>Navigator.of(ctx).push<void>(MaterialPageRoute<void>(
      builder:(_)=>_NetworkDetailsScreen(native:native))),
  );
}

class _NetworkDetailsScreen extends StatefulWidget {
  const _NetworkDetailsScreen({required this.native});
  final MethodChannel native;
  @override State<_NetworkDetailsScreen> createState()=>_NetworkDetailsScreenState();
}
class _NetworkDetailsScreenState extends State<_NetworkDetailsScreen> with WidgetsBindingObserver {
  final Map<String,_Observation> observations={};
  int stamp=0,provider=1;
  int? port;
  bool refreshing=false;
  String? busy;
  @override void initState(){
    super.initState();WidgetsBinding.instance.addObserver(this);refresh();
  }
  @override void dispose(){WidgetsBinding.instance.removeObserver(this);super.dispose();}
  @override void didChangeAppLifecycleState(AppLifecycleState state){
    if(state==AppLifecycleState.resumed&&busy==null)refresh();
  }
  Future<int> currentStamp() async {
    try{return await widget.native.invokeMethod<int>('networkRouteStamp')??0;}catch(_){return 0;}
  }
  Future<void> refresh() async {
    if(refreshing||busy!=null)return;
    setState(()=>refreshing=true);
    final current=await currentStamp();
    if(mounted)setState((){stamp=current;refreshing=false;});
  }
  Future<void> measure(String key,String method,[Map<String,dynamic>? args]) async {
    if(busy!=null||refreshing)return;
    setState(()=>busy=key);
    final start=await currentStamp();
    final timer=Stopwatch()..start();
    Map<String,dynamic> report;
    try{
      report=await widget.native.invokeMapMethod<String,dynamic>(method,args)??{'summary':'Результат не получен.'};
    }catch(_){report={'summary':'Проверка не завершилась. Повторите после стабилизации сети.'};}
    timer.stop();
    final end=await currentStamp();
    if(!mounted)return;
    setState((){
      stamp=end;
      observations[key]=_Observation(report,start>0&&start==end?end:0,DateTime.now(),timer.elapsedMilliseconds);
      busy=null;
    });
  }
  String detail(Map row){
    final text=row['detail']?.toString()??'';
    final ms=row['elapsedMs'];
    return ms is num&&ms>=0 ? '$text · ${ms.toInt()} мс' : text;
  }
  Widget observation(String key){
    final o=observations[key];if(o==null)return const SizedBox.shrink();
    final stale=o.stamp==0||o.stamp!=stamp;
    final note=o.report['note']?.toString()??'';
    final summary=o.report['summary']?.toString()??'Результат не получен.';
    final timing='Замер ${o.time} · ${o.elapsed} мс';
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      const SizedBox(height:14),
      Text(summary,style:const TextStyle(fontWeight:FontWeight.w600)),
      nodeNote(timing),
      if(stale)const Text('Сеть не подтверждена или изменилась после замера. Повторите проверку.',style:TextStyle(color:Colors.amber)),
      for(final row in o.rows)ListTile(
        dense:true,contentPadding:EdgeInsets.zero,
        leading:Icon(row['level']=='ok'?Icons.check_circle_outline:row['level']=='error'?Icons.error_outline:Icons.info_outline,
          color:row['level']=='ok'?dim:row['level']=='error'?Colors.redAccent:Colors.amber),
        title:Text(row['name']?.toString()??''),subtitle:Text(detail(row)),
      ),
      if(note.isNotEmpty)nodeNote(note),
      TextButton.icon(onPressed:() async{
        await Clipboard.setData(ClipboardData(text:[summary,timing,if(stale)'Сеть не подтверждена или изменилась',for(final row in o.rows)"${row['name']??''}: ${detail(row)}",note].join('\n')));
      },icon:const Icon(Icons.copy_outlined),label:const Text('Копировать результат')),
    ]);
  }
  bool get canRun=>busy==null&&!refreshing;
  @override Widget build(BuildContext context)=>Scaffold(
    appBar:AppBar(title:const Text('Подробная диагностика'),actions:[
      IconButton(tooltip:'Обновить состояние сети',onPressed:canRun?refresh:null,icon:const Icon(Icons.refresh))
    ]),
    body:ListView(padding:const EdgeInsets.all(16),children:[
      nodeCard([
        nodeSection(Icons.info_outline,'Только диагностика сети'),
        const Text('Даже успешный тест DNS, HTTPS или ByeDPI не означает, что источники поиска доступны. Эти тесты не меняют подключение поиска.'),
        TextButton.icon(onPressed:canRun?()=>Navigator.pop(context):null,
          icon:const Icon(Icons.arrow_back),label:const Text('Вернуться к поиску')),
        if(busy!=null)...[const LinearProgressIndicator(),nodeNote('Выполняется ручной тест…')],
      ],focus:true),
      nodeCard([
        nodeSection(Icons.network_check,'Контрольный HTTPS'),
        nodeNote('Основной маршрут · Android и Linux, нейтральные DNS/HTTPS'),
        const Text('Используется текущая сеть, включая уже настроенный вами роутер. Не нужен отдельный сервис.'),
        nodeButton('Проверить сеть Android и Linux',Icons.network_check,canRun?()=>measure('direct','networkDoctor'):null),
        observation('direct'),
      ]),
      nodeCard([
        nodeSection(Icons.lock_outline,'Контрольный DNS'),
        nodeNote('DNS-only тест · не включает DoH для Prowlarr или Android'),
        const Text('Сравнение A-ответа контрольного имени с системным DNS через выбранного оператора. Не исправляет IP/TLS/UDP-фильтрацию.'),
        DropdownButton<int>(value:provider,isExpanded:true,onChanged:canRun?(v){if(v!=null)setState(()=>provider=v);}:null,items:const[
          DropdownMenuItem(value:1,child:Text('Cloudflare · доверенный DoH')),
          DropdownMenuItem(value:2,child:Text('Google · доверенный DoH')),
        ]),
        nodeButton('Сравнить DNS через HTTPS',Icons.lock_outline,canRun?()=>measure('doh$provider','dohDoctor',{'provider':provider}):null),
        observation('doh$provider'),
      ]),
      ExpansionTile(
        title:const Text('Свой локальный прокси'),
        subtitle:const Text('Необязательно · для опытных пользователей'),
        children:[nodeCard([
        nodeSection(Icons.lan_outlined,'Локальный SOCKS5'),
        nodeNote('Необязательно. Только если вы уже запустили свой доверенный прокси на этом телефоне. Если его нет, пропустите этот блок.'),
        const Text('Введите его порт. Проверяются два подключения к контрольному сайту, а не поиск.'),
        TextField(key:const Key('route-proxy-port'),keyboardType:TextInputType.number,
          inputFormatters:[FilteringTextInputFormatter.digitsOnly,LengthLimitingTextInputFormatter(5)],
          enabled:canRun,decoration:const InputDecoration(labelText:'Порт вашего прокси',hintText:'Например, 1080',prefixText:'127.0.0.1:'),
          onChanged:(value){final n=int.tryParse(value);setState(()=>port=n!=null&&n>=1&&n<=65535?n:null);}),
        nodeButton('Сравнить соединения SOCKS5',Icons.network_check,canRun&&port!=null?()=>measure('proxy','localProxyDoctor',{'port':port}):null),
        nodeButton('Назначить свой прокси источнику',Icons.tune,canRun&&port!=null?()=>Navigator.of(context).push(
          MaterialPageRoute<void>(builder:(_)=>ScopedProxyScreen(native:widget.native,initialPort:port))):null),
        nodeNote('Только ваш доверенный локальный прокси. Пропустите настройку, если его нет.'),
        observation('proxy'),
      ])]),
      ExpansionTile(
        title:const Text('Контрольный тест ByeDPI'),
        subtitle:const Text('Не назначает подключение поиску'),
        children:[EmbeddedByeDpiCard(native:widget.native,canRun:canRun,showSourceEntry:false)],
      ),
      ExpansionTile(
        title:const Text('Проверка устройств с root'),
        subtitle:const Text('Не требуется для обычного поиска'),
        children:[RootCompatibilityCard(native:widget.native,canRun:canRun,
          onNetworkTest:()=>measure('rootExternal','networkDoctor'),
          networkResult:observation('rootExternal'))],
      ),
    ]),
  );
}
