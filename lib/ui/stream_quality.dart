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
    return Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      const Divider(height:24),
      const Text('Качество потока',style:TextStyle(fontWeight:FontWeight.w600)),
      Text('Средний битрейт файла: ${rate("bitrateMbps")}'),
      Text('Телефон → ТВ, полезные байты видео: ${enough?rate("measuredMbps"):"$samples из 3 измерений"}'),
      if(age is num&&enough)Text('Последний интервал: ${(age/1000).round()} с назад · HTTPS, включая установление связи'),
      if(enough)Text('Ориентир с запасом: ${rate("recommendedMbps")}'),
      if(!enough)const Text('Пока недостаточно сопоставимых измерений этого сеанса.'),
      if(risk)Text('Средний битрейт выше ориентира. Возможна буферизация; просмотр не блокируется.',
        style:TextStyle(color:Theme.of(context).colorScheme.error)),
      if(status=='within_estimate')const Text('По среднему битрейту есть запас. Пики и возможности декодера могут отличаться.'),
      if(status=='partial'||status=='partial_risk')const Text('Оценка частичная: не все участки пути измерены.'),
    ]);
  }
}
