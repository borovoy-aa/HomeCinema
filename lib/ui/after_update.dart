import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import '../after_update.dart';
import 'components.dart';
import 'remote_pad.dart';

class AfterUpdateScreen extends StatefulWidget {
  const AfterUpdateScreen({super.key,required this.native,required this.tvId,required this.tvName});
  final MethodChannel native;
  final String? tvId,tvName;
  @override
  State<AfterUpdateScreen> createState()=>_AfterUpdateScreenState();
}

class _AfterUpdateScreenState extends State<AfterUpdateScreen> with WidgetsBindingObserver {
  UpdateScope? scope;
  UpdateHistory history=UpdateHistory();
  bool busy=false,foreground=true,chart=false;
  int visit=0;
  String notice='Подключите телефон и выбранный ТВ к одной сети.';
  bool valid(int id)=>mounted&&foreground&&visit==id;
  @override
  void initState(){
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    WidgetsBinding.instance.addPostFrameCallback((_) {if(mounted)refresh();});
  }
  @override
  void dispose(){
    visit++;
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }
  @override
  void didChangeAppLifecycleState(AppLifecycleState state){
    foreground=state==AppLifecycleState.resumed;
    if(!foreground){
      visit++;
      if(mounted)setState((){scope=null;busy=false;notice='Проверка прервана. Обновите состояние перед новым замером.';});
    }
  }
  Future<UpdateScope?> read({bool capture=false})async{
    try{return UpdateScope.parse(await widget.native.invokeMethod('afterUpdateSnapshot',{'id':widget.tvId,'capture':capture}));}catch(_){return null;}
  }
  Future<void> refresh()async{
    if(busy||!foreground)return;
    final id=++visit;setState(()=>busy=true);
    var stored=UpdateHistory();
    try{stored=UpdateHistory.parse(await widget.native.invokeMethod<String>('afterUpdateRead')??'');}catch(_){}
    final result=await read();
    if(!valid(id))return;
    setState((){scope=result;history=stored;busy=false;
      notice=result==null?'Нет свежего подтверждения выбранного ТВ и профиля. Подключите ТВ, откройте NODE01 и обновите состояние.':
        'Готово к замеру. Запустите контрольный ролик на выбранном ТВ.';});
  }
  Future<void> save(UpdateHistory next,int id,String message,UpdateScope? fresh)async{
    bool stored=false;
    try{stored=await widget.native.invokeMethod<bool>('afterUpdateSave',{'data':next.json})==true;}catch(_){}
    if(!valid(id))return;
    setState((){if(stored){history=next;scope=fresh;}busy=false;notice=stored?message:'Не удалось сохранить замер. Повторите вручную.';});
  }
  Future<void> capture()async{
    final before=scope;
    if(before==null||busy||!foreground)return;
    final id=++visit;setState(()=>busy=true);
    final after=await read(capture:true);
    if(!valid(id))return;
    final row=after==null?null:UpdateSample.video(before,after);
    final next=UpdateHistory(history.samples);
    if(row==null||!next.add(row)){
      setState((){busy=false;notice='Новый полный замер не подтверждён. На ТВ откройте «Проверка видео → Замер после обновления», дождитесь конца ролика и повторите сохранение.';});
      return;
    }
    await save(next,id,'Замер сохранён. Для медианы нужны не менее трёх новых полных прогонов каждой версии.',after);
  }
  Future<void> remote()async{
    final before=scope, tv=widget.tvId;
    if(before==null||tv==null||busy||!foreground)return;
    final id=++visit;setState(()=>busy=true);
    final rows=<Map<String,int>>[];
    await Navigator.of(context).push(MaterialPageRoute<void>(builder:(_)=>Scaffold(
      appBar:AppBar(title:const Text('Замер пульта')),
      body:SafeArea(child:Column(children:[
        Padding(padding:const EdgeInsets.all(14),child:nodeNote('На ТВ откройте список. Нажмите «Вниз» отдельно четыре или больше раз. Первый холодный запуск и удержание кнопки не сохраняются. Вернитесь назад для записи замеров. Ответ ADB не доказывает видимое действие.')),
        Expanded(child:RemotePad(native:widget.native,id:tv,enabled:true,openStorage:null,openApps:null,
          onMeasured:(value){if(rows.length>=5)rows.removeAt(0);rows.add(value);})),
      ])))));
    if(!valid(id))return;
    final after=await read();
    if(!valid(id))return;
    final next=UpdateHistory(history.samples);
    int added=0;
    final marker=DateTime.now().microsecondsSinceEpoch;
    if(after!=null){
      for(var i=0;i<rows.length;i++){
        final item=UpdateSample.remote(before,after,rows[i],marker+i);
        if(item!=null&&next.add(item))added++;
      }
    }
    if(added==0){setState((){busy=false;notice='Нет сопоставимых ответов тёплого ADB. Повторите ручную проверку.';});return;}
    await save(next,id,'Сохранено ответов пульта: $added. Подтверждение видимого действия не измерено.',after);
  }
  Future<void> clear()async{
    final agreed=await showDialog<bool>(context:context,builder:(ctx)=>AlertDialog(
      title:const Text('Удалить все замеры?'),
      content:const Text('Сравнение с предыдущей версией будет недоступно, пока вы не соберёте новые данные.'),
      actions:[TextButton(onPressed:()=>Navigator.pop(ctx,false),child:const Text('Отмена')),
        FilledButton(onPressed:()=>Navigator.pop(ctx,true),child:const Text('Удалить'))]));
    if(agreed!=true||!mounted||!foreground||busy)return;
    final id=++visit;setState(()=>busy=true);
    await save(UpdateHistory(),id,'Локальные замеры удалены.',scope);
  }
  static const labels={
    'firstFrameMs':'Первый кадр','stallCount':'Остановки','stallMs':'Время остановок',
    'phonePssKb':'Память телефона (PSS)','tvPssKb':'Память ТВ (PSS)',
    'clientMs':'Нажатие → ответ','queueMs':'Очередь Flutter до отправки','invokeMs':'Отправка → ответ',
    'workerQueueMs':'Очередь Mi8','nativeDispatchMs':'Mi8: до начала сеанса',
    'sessionMs':'Работа нативного сеанса','adbMs':'Команда ADB → ответ',
  };
  String number(double value,String key)=>key.endsWith('PssKb')?'${(value/1024).toStringAsFixed(1)} МиБ':
    key=='stallCount'?value.toStringAsFixed(value==value.roundToDouble()?0:1):'${value.toStringAsFixed(0)} мс';
  String summary(List<UpdateSample> rows,String key){
    final value=UpdateHistory.median(rows,key),count=UpdateHistory.values(rows,key).length;
    return value==null?(count==0?'Нет данных':'$count из 3 замеров'):'${number(value,key)} · n=$count';
  }
  Widget row(String key,List<UpdateSample> before,List<UpdateSample> after){
    final items=[...UpdateHistory.values(before,key),...UpdateHistory.values(after,key)];
    final max=items.isEmpty?1:items.reduce((a,b)=>a>b?a:b)+1;
    return Padding(padding:const EdgeInsets.only(top:10),child:Column(crossAxisAlignment:CrossAxisAlignment.stretch,children:[
      Text(labels[key]!,style:const TextStyle(fontWeight:FontWeight.w600)),
      Text('До: ${summary(before,key)}'),
      Text('Сейчас: ${summary(after,key)}'),
      if(chart)for(final group in [before,after])...[
        nodeNote(identical(group,before)?'До · отдельные замеры':'Сейчас · отдельные замеры'),
        for(final v in UpdateHistory.values(group,key))Padding(padding:const EdgeInsets.only(top:3),child:Row(children:[
          Expanded(child:LinearProgressIndicator(value:v/max)),const SizedBox(width:8),Text(number(v.toDouble(),key)),
        ])),
      ],
    ]));
  }
  @override
  Widget build(BuildContext context){
    final active=scope, previous=active==null?<UpdateSample>[]:history.previous(active),
      current=active==null?<UpdateSample>[]:history.latest(active);
    return Scaffold(appBar:AppBar(title:const Text('После обновления')),
      body:SafeArea(child:ListView(padding:const EdgeInsets.all(16),children:[
        nodeCard([
          nodeSection(Icons.analytics_outlined,'Контрольный замер'),
          nodeNote(widget.tvName??'ТВ не выбран'),
          if(active!=null)nodeNote('Коды телефона / ТВ: ${active.version}'),
          Text(busy?'Проверяем…':notice),
          nodeButton('Обновить состояние',Icons.refresh,busy?null:refresh),
        ],focus:true),
        nodeCard([
          nodeSection(Icons.play_circle_outline,'Одинаковый ролик · 360p'),
          nodeNote('На выбранном ТВ: Lampa → NODE01 · Проверка видео → Замер после обновления. Дождитесь окончания шестисекундного ролика без перемоток. Потом нажмите здесь. Повторите 3–5 раз в тех же условиях до и после обновления. Это локальный тест, не проверка фильма 4K.'),
          nodeButton('Сохранить новый замер',Icons.save_outlined,busy||active==null?null:capture),
        ]),
        nodeCard([
          nodeSection(Icons.touch_app_outlined,'Анализ задержки пульта'),
          nodeNote('Проверяются только отдельные нажатия «Вниз» по уже открытой связи. Времена этапов пересекаются: их нельзя складывать. Приём внутри ТВ и фактическое изменение на экране протокол ADB не измеряет.'),
          nodeButton('Измерить пульт',Icons.settings_remote,busy||active==null?null:remote),
        ]),
        nodeCard([
          nodeSection(Icons.show_chart,'Сравнение'),
          nodeNote(previous.isEmpty?'Нет сопоставимой базы до обновления. Старые версии не сохраняли эти измерения.':'До · коды телефона / ТВ: ${previous.first.version}'),
          nodeNote('Медиана появится после трёх измерений для каждой строки. Память — PSS процесса приложения, без внешнего WebView и серверных процессов; телефон измеряется при сохранении, ТВ — после конца ролика.'),
          nodeNote('Сравниваются только та же привязка устройства и побайтово тот же системный ролик. Поддерживайте одинаковые Wi-Fi, фоновые приложения и условия; их совпадение не доказано автоматически.'),
          for(final key in updateMetrics)row(key,previous,current),
          const Text('Приём / видимое действие ТВ: не измерено.'),
          TextButton.icon(onPressed:()=>setState(()=>chart=!chart),icon:const Icon(Icons.bar_chart),label:Text(chart?'Скрыть графики':'Показать графики')),
        ]),
        TextButton.icon(onPressed:busy?null:clear,icon:const Icon(Icons.delete_outline),label:const Text('Очистить локальные замеры')),
      ])));
  }
}
