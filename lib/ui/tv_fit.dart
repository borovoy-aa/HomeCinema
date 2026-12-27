import 'package:material_ui/material_ui.dart';

/// One read-only snapshot of evidence for the selected TV. The diagnostic
/// clip and measured route are never promoted to compatibility of this file.
class TvFit extends StatelessWidget {
  const TvFit({super.key, required this.report, this.relay=false, this.compact=false});
  final Map report;
  final bool relay,compact;

  double? rate(String key) {
    final value=report[key];
    return value is num&&value.isFinite&&value>0&&value<=100000?value.toDouble():null;
  }
  int? age(String key,int max) {
    final value=report[key];
    return value is int&&value>=0&&value<=max?(value/1000).round():null;
  }
  @override
  Widget build(BuildContext context) {
    final tested=report['testedHeight'],testAge=age('testAgeMs',150000);
    final observed=report['testKind']=='h264_hls_silent_10fps'&&[360,1080,2160].contains(tested)&&testAge!=null;
    final measured=rate('measuredPhoneTvMbps'),recommended=rate('recommendedMbps'),networkAge=age('measurementAgeMs',60000);
    final comparable=measured!=null&&recommended!=null&&networkAge!=null;
    final average=rate('averageMbps');
    final risk=comparable&&average!=null&&report['networkStatus']=='risk';
    final details=Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      if(!compact)const Text('Подойдёт для этого ТВ?',style:TextStyle(fontWeight:FontWeight.w600)),
      const Text('Не проверено: фактическое воспроизведение этого файла ещё не подтверждено.'),
      if(observed)Text('ТВ декодировал тестовый ролик H.264, ${tested}p, 10 кадр/с, без звука (HLS). На момент проверки: $testAge с назад. Это не гарантия для другого файла и плеера.')
      else const Text('Нет свежего подтверждения декодирования на выбранном ТВ.'),
      if(measured!=null&&recommended!=null&&networkAge!=null)...[
        Text('Телефон → ТВ: ${measured.toStringAsFixed(1)} Мбит/с по полезным байтам текущего видео. Ориентир с запасом: ${recommended.toStringAsFixed(1)} Мбит/с. На момент проверки: $networkAge с назад.'),
        if(average!=null&&risk)Text('Средний битрейт этого файла (${average.toStringAsFixed(1)} Мбит/с) выше ориентира. При остановках попробуйте другое видео с меньшим средним битрейтом (ориентир до ${recommended.toStringAsFixed(1)} Мбит/с).',style:TextStyle(color:Theme.of(context).colorScheme.error))
        else if(average!=null&&report['networkStatus']=='within_estimate')const Text('По среднему битрейту есть сетевой запас; пики и декодирование не проверены.'),
      ] else const Text('Телефон → ТВ: свежих замеров полезного потока недостаточно.'),
      if(relay)...[
        const Text('Источник → телефон: не измерено.'),
        const Text('Длительность и битрейт файлов раздачи неизвестны. Размер сам по себе не определяет нагрузку или качество.'),
      ],
      const Text('Выбор файла остаётся за вами. Проверка не запускает видео и не меняет качество.'),
    ]);
    if(!compact)return details;
    return ExpansionTile(tilePadding:EdgeInsets.zero,childrenPadding:const EdgeInsets.only(bottom:8),title:const Text('Подойдёт для этого ТВ?'),subtitle:const Text('Не проверено · битрейт файлов неизвестен'),children:[details]);
  }
}
