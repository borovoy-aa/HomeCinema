import 'package:material_ui/material_ui.dart';
import 'playback_status_poll.dart';

/// A single explanation for an already submitted viewing attempt.
/// All evidence is allowlisted. No provider error, URL or arbitrary strings.
class PlaybackIssue {
  const PlaybackIssue(this.stage,this.reason,{this.choose=false,this.afterStart=false,this.message});
  final String stage,reason;
  final bool choose,afterStart;
  final String? message;

  static PlaybackIssue? from(Map row){
    final status=row['status'];
    final reason=row['reason'];
    final stale=PlaybackStatusPoll.active(status)&&row['playerFresh']==false;
    final failure=const ['failed','expired','launch_unconfirmed','unknown','refused','tv_unready','tv_upgrade',
      'replacement_required','stale_result','unsupported_quality','unsupported_source','capacity','conflict','stale_binding'].contains(status);
    if(!failure&&!stale)return null;
    final stage=switch(row['lastStage']){
      'offered'=>'Команда принята станцией. Приём ТВ не подтверждён.',
      'accepted'=>'ТВ принял команду.',
      'loading'=>'ТВ подтвердил начало загрузки.',
      'playing'=>'Плеер подтвердил кадр.',
      _=>stale?'Плеер ранее подтвердил просмотр.':'Последний этап не подтверждён.',
    };
    final afterStart=row['lastStage']=='playing'||stale;
    PlaybackIssue issue(String text,{bool choose=false,String? message})=>PlaybackIssue(stage,text,choose:choose,afterStart:afterStart,message:message);
    if(stale)return issue('Последний ответ плеера устарел. Текущее состояние неизвестно.');
    if(status=='launch_unconfirmed')return issue('Истёк срок ожидания подтверждения. Причина сбоя неизвестна.',message:'ТВ не подтвердил запуск. Проверьте состояние.');
    if(status=='expired')return issue('Истёк срок команды или сеанса. Точная причина неизвестна.');
    if(status=='unknown')return issue('Ответ о текущем состоянии не получен. Причина неизвестна.');
    if(status=='failed'){
      return switch(reason){
        'network'=>issue('Плеер сообщил, что не получил данные. Где произошёл сетевой сбой, пока неизвестно.'),
        'decode'=>issue('ТВ сообщил об ошибке декодирования видео.',choose:true),
        'access'=>issue('Плеер сообщил, что доступ к видео недоступен.'),
        'unsupported'=>issue('ТВ сообщил о неподдерживаемом формате.',choose:true),
        'timeout'=>issue('Первый кадр не подтверждён вовремя. Причина задержки неизвестна.'),
        'replacement_changed'=>issue('Состояние предыдущего просмотра изменилось.',choose:true),
        'player'=>issue('Плеер сообщил об ошибке. Тип сбоя не уточнён.'),
        _=>issue('Попытка завершилась ошибкой. Точная причина не подтверждена.'),
      };
    }
    return switch(status){
      'tv_upgrade'=>issue('Версия клиента ТВ не поддерживает эту команду.'),
      'tv_unready'||'stale_binding'=>issue('Сейчас нет подтверждённой связи с выбранным ТВ.'),
      'replacement_required'||'conflict'=>issue('Команда не принята: текущий просмотр или запрос изменился.',choose:true),
      'stale_result'=>issue('Срок действия выбранного результата истёк.',choose:true),
      'unsupported_quality'||'unsupported_source'=>issue('Выбранный вариант не поддерживается.',choose:true),
      'capacity'=>issue('Достигнут лимит активных команд.'),
      _=>issue('Команда не принята. Точная причина не подтверждена.'),
    };
  }
}

class PlaybackIssueCard extends StatelessWidget {
  const PlaybackIssueCard({super.key,required this.issue,required this.onRefresh,this.onChoose});
  final PlaybackIssue issue;
  final VoidCallback? onRefresh,onChoose;

  @override
  Widget build(BuildContext context){
    final choose=issue.choose&&onChoose!=null;
    return Column(crossAxisAlignment:CrossAxisAlignment.start,children:[
      Text(issue.afterStart?'Почему просмотр не подтверждён?':'Почему не запустилось?',style:Theme.of(context).textTheme.titleMedium),
      if(issue.message!=null)Text(issue.message!),
      const SizedBox(height:4),
      Text('Последний подтверждённый этап: ${issue.stage}'),
      const SizedBox(height:4),
      Text(issue.reason,key:const ValueKey('playbackIssueReason')),
      const SizedBox(height:8),
      OutlinedButton.icon(key:const ValueKey('playbackIssueAction'),
        onPressed:choose?onChoose:onRefresh,
        icon:Icon(choose?Icons.arrow_back:Icons.refresh),
        label:Text(choose?'К имеющимся вариантам':'Проверить состояние')),
    ]);
  }
}
