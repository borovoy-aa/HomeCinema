import 'package:material_ui/material_ui.dart';

/// A real native-media transport observation, not a Wi-Fi link rate or a
/// neutral synthetic LAN diagnostic. Does not change quality automatically.
class StreamQuality extends StatelessWidget {
  const StreamQuality({super.key,required this.report});
  final Map report;
  String rate(String key){
    final value=report[key];
    return value is num&&value.isFinite&&value>0?'${value.toStringAsFixed(1)} Мбит/с':'Не измерено';
  }
  @override
  Widget build(BuildContext context){
    final samples=report['samples'] is num?(report['samples'] as num).toInt().clamp(0,3):0;
    final age=report['ageMs'];
    final enough=samples>=3&&report['measuredMbps'] is num;
    final status=report['status'];
    final risk=status=='risk'||status=='partial_risk';
    final online=report['direction']=='source_to_tv';
    final declared=report['bitrateBasis']=='declared_hls_average';
    final peakRisk=report['peakRisk']==true;
    final estimate=report['bufferEstimateBytes'];
    final observed=report['observedForwardBufferMs'];
    return Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      const Divider(height:24),
      const Text('Качество потока',style:TextStyle(fontWeight:FontWeight.w600)),
      Text('${online?(declared?"Средний битрейт HLS (заявлен)":"Битрейт варианта"):"Средний битрейт файла"}: ${rate("bitrateMbps")}'),
      if(report['declaredPeakMbps'] is num)Text('Пиковый битрейт HLS (заявлен): ${rate("declaredPeakMbps")}'),
      Text('${report["direction"]=="source_to_tv"?"Источник → ТВ":"Телефон → ТВ"}, полезные байты видео: ${enough?rate("measuredMbps"):"$samples из 3 измерений"}'),
      if(report['sourceLegUnknown']==true)const Text('Источник → телефон: точных измерений нет.'),
      if(age is num&&enough)Text('Последний интервал: ${(age/1000).round()} с назад · ${report["method"]=="player_payload"?"полные HLS-фрагменты":"HTTPS, включая установление связи"}'),
      if(enough)Text('Ориентир с запасом: ${rate("recommendedMbps")}'),
      if(!enough)const Text('Пока недостаточно сопоставимых измерений этого сеанса.'),
      if(risk)Text('Средний битрейт выше ориентира. Возможна буферизация; просмотр не блокируется.',
        style:TextStyle(color:Theme.of(context).colorScheme.error)),
      if(peakRisk)Text('Заявленный пиковый битрейт выше ориентира. Возможны остановки; попробуйте более низкое качество.',
        style:TextStyle(color:Theme.of(context).colorScheme.error)),
      if(status=='within_estimate'&&!peakRisk)const Text('По среднему битрейту есть запас. Пики и возможности декодера могут отличаться.'),
      if(online)Text(observed is num&&observed.isFinite&&observed>=0
        ?'В буфере впереди: ${(observed/1000).toStringAsFixed(1)} с (по данным плеера).'
        :'Время видео в буфере впереди: нет свежих данных.'),
      if(estimate is num&&estimate>0&&report['bufferApplied']==false)
        Text('Расчёт для ${report["bufferEstimateSeconds"]} с видео: ${(estimate/1000000).toStringAsFixed(1)} МБ. Расчёт, не объём памяти плеера.'),
      if(status=='partial'||status=='partial_risk')const Text('Оценка частичная: не все участки пути измерены.'),
    ]);
  }
}

/// Observations come from native player callbacks, never from a timer alone.
class PlaybackTimingCard extends StatelessWidget {
  const PlaybackTimingCard({super.key,required this.timing,this.online=false,this.automatic=false});
  final Map timing;
  final bool online,automatic;
  String seconds(Object? value)=>value is num&&value>=0
    ? '${(value/1000).toStringAsFixed(1)} с' : '—';
  @override
  Widget build(BuildContext context)=>Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
    const Divider(height:24),
    const Text('Работа плеера',style:TextStyle(fontWeight:FontWeight.w600)),
    Text('Первый кадр после открытия плеера: ${seconds(timing["firstFrameMs"])}'),
    if(timing['stallCount'] is num)
      Text('Остановки: ${timing["stallCount"]} · ${seconds(timing["stallMs"])}'),
    if(timing['buffering']==true)const Text('Плеер сообщает о буферизации'),
    if(timing['advice']=='lower')Text(online
      ?'Две или более остановки за минуту. Попробуйте более низкое качество.'
      :'Две или более остановки за минуту. Попробуйте другой файл с меньшим битрейтом.'),
    if(timing['advice']=='stable')Text(online&&automatic?'Последние две минуты без остановок. Можно проверить более высокое качество.':'Последние две минуты без остановок.'),
    const Text('Размер буфера не сообщается плеером.'),
  ]);
}
