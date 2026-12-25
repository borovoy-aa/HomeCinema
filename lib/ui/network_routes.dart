import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import '../palette.dart';
import 'components.dart';
import 'root_compatibility.dart';
import 'scoped_proxy.dart';

class _Observation {
  const _Observation(this.report,this.stamp,this.at,this.elapsed);
  final Map<String,dynamic> report;
  final int stamp,elapsed;
  final DateTime at;
  String get time => [at.hour,at.minute,at.second].map((v)=>v.toString().padLeft(2,'0')).join(':');
  List<Map> get rows=>(report['rows'] as List? ?? const []).whereType<Map>().toList();
}

/// User-driven observations and compatibility options, not a global proxy
/// selector. Unsupported engines are deliberately not interactive.
class NetworkRoutesScreen extends StatefulWidget {
  const NetworkRoutesScreen({super.key,required this.native});
  final MethodChannel native;
  @override State<NetworkRoutesScreen> createState()=>_NetworkRoutesScreenState();
}
class _NetworkRoutesScreenState extends State<NetworkRoutesScreen> with WidgetsBindingObserver {
  final Map<String,_Observation> observations={};
  int stamp=0,provider=1,label=0;
  int? port;
  bool confirmed=false,refreshing=false;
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
          color:row['level']=='ok'?successColor:row['level']=='error'?Colors.redAccent:Colors.amber),
        title:Text(row['name']?.toString()??''),subtitle:Text(detail(row)),
      ),
      if(note.isNotEmpty)nodeNote(note),
      TextButton.icon(onPressed:() async{
        await Clipboard.setData(ClipboardData(text:[summary,timing,if(stale)'Сеть не подтверждена или изменилась',for(final row in o.rows)"${row['name']??''}: ${detail(row)}",note].join('\n')));
      },icon:const Icon(Icons.copy_outlined),label:const Text('Копировать результат')),
    ]);
  }
  Widget planned(String title,String note)=>nodeCard([
    nodeSection(Icons.info_outline,title),
    nodeNote('Ещё не встроено / не подтверждено'),
    Text(note),
  ]);
  String p2pRate(_Observation o){
    final n=o.report['bytes'],ms=o.report['elapsedMs'];
    if(o.report['status']!=3||n is! num||ms is! num||ms<=0)return 'нет сопоставимого замера';
    return '${(n*8/(ms*1000)).toStringAsFixed(2)} Мбит/с · ${(n/1048576).toStringAsFixed(2)} МиБ';
  }
  Widget p2pComparison(){
    final a=observations['p2p1'],b=observations['p2p2'];
    if(a==null||b==null)return const SizedBox.shrink();
    return Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      const Divider(),
      nodeTitle('Ручное сравнение A / B'),
      Text('A · ${a.time}: ${p2pRate(a)}'),
      Text('B · ${b.time}: ${p2pRate(b)}'),
      nodeNote('Это исторические ручные метки, не определённые приложением режимы сети. Сравнивайте одинаковый разрешённый материал; кэш, пиры и нагрузка могут различаться.'),
    ]);
  }
  bool get canRun=>busy==null&&!refreshing;
  @override Widget build(BuildContext context)=>Scaffold(
    appBar:AppBar(title:const Text('Сетевые маршруты'),actions:[
      IconButton(tooltip:'Обновить состояние сети',onPressed:canRun?refresh:null,icon:const Icon(Icons.refresh))
    ]),
    body:ListView(padding:const EdgeInsets.all(16),children:[
      nodeCard([
        nodeSection(Icons.route_outlined,'Варианты подключения'),
        const Text('Выберите ручную проверку или отдельный профиль источника. NODE01 не меняет системную сеть, DNS, роутер или источники автоматически.'),
        nodeNote('Основной сценарий без root и VPN. Результат одного контрольного HTTPS-узла не означает доступность всех источников или торрентов. При смене сети обновите состояние; замеры не выполняются в фоне.'),
        if(busy!=null)...[const LinearProgressIndicator(),nodeNote('Выполняется ручной тест…')],
      ],focus:true),
      nodeCard([
        nodeSection(Icons.network_check,'Штатное соединение'),
        nodeNote('Основной маршрут · Android и Linux, нейтральные DNS/HTTPS'),
        const Text('Используется текущая сеть, включая уже настроенный вами роутер. Не нужен отдельный сервис.'),
        nodeButton('Проверить сеть Android и Linux',Icons.network_check,canRun?()=>measure('direct','networkDoctor'):null),
        observation('direct'),
      ]),
      nodeCard([
        nodeSection(Icons.lock_outline,'Защищённый DNS'),
        nodeNote('DNS-only тест · не включает DoH для Prowlarr или Android'),
        const Text('Сравнение A-ответа контрольного имени с системным DNS через выбранного оператора. Не исправляет IP/TLS/UDP-фильтрацию.'),
        DropdownButton<int>(value:provider,isExpanded:true,onChanged:canRun?(v){if(v!=null)setState(()=>provider=v);}:null,items:const[
          DropdownMenuItem(value:1,child:Text('Cloudflare · доверенный DoH')),
          DropdownMenuItem(value:2,child:Text('Google · доверенный DoH')),
        ]),
        nodeButton('Сравнить DNS через HTTPS',Icons.lock_outline,canRun?()=>measure('doh$provider','dohDoctor',{'provider':provider}):null),
        observation('doh$provider'),
      ]),
      nodeCard([
        nodeSection(Icons.lan_outlined,'Локальный SOCKS5'),
        nodeNote('Требуется ваш уже запущенный доверенный прокси · только localhost'),
        const Text('Адрес 127.0.0.1. Два коротких HTTPS-запроса к Alpine: непосредственно и через локальный прокси.'),
        TextField(key:const Key('route-proxy-port'),keyboardType:TextInputType.number,
          inputFormatters:[FilteringTextInputFormatter.digitsOnly,LengthLimitingTextInputFormatter(5)],
          enabled:canRun,decoration:const InputDecoration(labelText:'Порт SOCKS5',hintText:'1–65535'),
          onChanged:(value){final n=int.tryParse(value);setState(()=>port=n!=null&&n>=1&&n<=65535?n:null);}),
        nodeButton('Сравнить соединения SOCKS5',Icons.network_check,canRun&&port!=null?()=>measure('proxy','localProxyDoctor',{'port':port}):null),
        nodeButton('Профиль SOCKS5 для источника',Icons.tune,canRun?()=>Navigator.of(context).push(
          MaterialPageRoute<void>(builder:(_)=>ScopedProxyScreen(native:widget.native,initialPort:port))):null),
        nodeNote('Отдельное назначение выбранному разрешённому источнику с подтверждением и откатом. P2P-маршрут не меняется.'),
        observation('proxy'),
      ]),
      nodeCard([
        nodeSection(Icons.speed,'Замер текущего P2P'),
        nodeNote('Локальный TorrServer · два числовых снимка за несколько секунд. Ничего не добавляется и не запускается.'),
        const Text('Откройте один разрешённый контрольный материал. Варианты A/B указываете сами для сравнения; приложение не распознаёт режим роутера.'),
        DropdownButton<int>(value:label,isExpanded:true,onChanged:canRun?(v){if(v!=null)setState(()=>label=v);}:null,items:const[
          DropdownMenuItem(value:0,child:Text('Текущая сеть')),
          DropdownMenuItem(value:1,child:Text('Вариант A (ручная метка)')),
          DropdownMenuItem(value:2,child:Text('Вариант B (ручная метка)')),
        ]),
        CheckboxListTile(value:confirmed,onChanged:canRun?(v)=>setState(()=>confirmed=v??false):null,contentPadding:EdgeInsets.zero,
          title:const Text('Открыт один разрешённый тестовый материал')),
        nodeButton('Измерить P2P',Icons.speed,canRun&&confirmed?()=>measure('p2p$label','p2pMeasure',{'label':label}):null),
        observation('p2p$label'),p2pComparison(),
      ]),
      planned('Локальный HTTP-прокси','Prowlarr поддерживает отдельный HTTP-прокси. Собственный профиль и проверка ещё не реализованы.'),
      planned('Встроенный rootless-движок','ByeDPI и сходные решения исследованы; нужен безопасный source-pinned ARM64 компонент без глобального VPN, с явным запуском/остановкой и ограничением назначений. Пока не включается.'),
      RootCompatibilityCard(native:widget.native,canRun:canRun,
        onNetworkTest:()=>measure('rootExternal','networkDoctor'),
        networkResult:observation('rootExternal')),
    ]),
  );
}
