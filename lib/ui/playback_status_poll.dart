import 'dart:async';

/// Single-flight, bounded observation of an already submitted command.
/// Never issues a launch or retries one. Native status reads are read-only.
class PlaybackStatusPoll {
  PlaybackStatusPoll({required this.fetch, required this.onStatus});
  final Future<Map<String,dynamic>?> Function(String command) fetch;
  final void Function(Map<String,dynamic>) onStatus;
  String? _command;
  int _generation=0, _checks=0, _inFlightGeneration=-1;
  bool _visible=true, _disposed=false, _inFlight=false, _queued=false, _expired=false, _observed=false;
  Timer? _timer, _deadline;
  Map<String,dynamic>? _pendingRow;
  String? _lastStage;
  Map<String,dynamic>? _lastActive;
  int _misses=0;
  static const _recoverySeconds=[2,5,15];

  static bool pending(Object? state)=>const ['offered','accepted','loading'].contains(state);
  static bool active(Object? state)=>const ['playing','paused'].contains(state);
  void select(String command) {
    if(_disposed||_command==command)return;
    _command=command;_generation++;_checks=0;_expired=false;_queued=false;_observed=false;
    _timer?.cancel();_deadline?.cancel();_deadline=null;_pendingRow=null;_lastStage=null;_lastActive=null;_misses=0;
  }
  void clearSelection(){
    if(_disposed)return;
    _command=null;_generation++;_checks=0;_expired=false;_queued=false;_observed=false;
    _timer?.cancel();_deadline?.cancel();_deadline=null;_pendingRow=null;_lastStage=null;_lastActive=null;_misses=0;
  }
  void setVisible(bool visible){
    if(_disposed||_visible==visible)return;
    _visible=visible;_generation++;
    _timer?.cancel();_deadline?.cancel();_deadline=null;_queued=false;
    if(visible){if(_pendingRow!=null)_apply(_pendingRow!);unawaited(refresh());}
  }
  void dispose(){
    _disposed=true;_generation++;_timer?.cancel();_deadline?.cancel();_deadline=null;_queued=false;
  }
  void offer(String command,Map<String,dynamic> row){
    if(_disposed||!_visible||_command!=command||_observed)return;
    _apply(row);
  }
  void _apply(Map<String,dynamic> row){
    if(_disposed||!_visible)return;
    final state=row['status'];
    final stage=row['lastStage'];
    // Last confirmed stage is scoped to the selected command and survives
    // a missing status response, but never fabricates another milestone.
    const stages=['offered','accepted','loading','playing'];
    final candidate=stage is String&&stages.contains(stage)?stage:state=='paused'?'playing':state;
    if(candidate is String&&stages.indexOf(candidate)>stages.indexOf(_lastStage??''))_lastStage=candidate;
    if(_lastStage!=null)row={...row,'lastStage':_lastStage};
    _timer?.cancel();
    if (state!='unknown' && state!=null) {
      _misses=0;
      _lastActive=active(state)?row:null;
    }
    if(pending(state)){
      _pendingRow=row;
      if(_checks>=45||_expired){
        _expired=true;_deadline?.cancel();_deadline=null;
        onStatus({...row,'status':'launch_unconfirmed'});
        return;
      }
      _deadline??=Timer(const Duration(seconds:90),(){
        _deadline=null;_expired=true;_timer?.cancel();
        if(!_disposed&&_visible&&_pendingRow!=null)onStatus({..._pendingRow!,'status':'launch_unconfirmed'});
      });
      onStatus(row);
      _timer=Timer(const Duration(seconds:2),()=>unawaited(refresh()));
    }else{
      if((state=='unknown'||state==null)&&_pendingRow!=null){
        if(_expired||_checks>=45){_expired=true;_deadline?.cancel();_deadline=null;onStatus({..._pendingRow!,'status':'launch_unconfirmed'});}
        else {_timer=Timer(const Duration(seconds:2),()=>unawaited(refresh()));}
        return;
      }
      if((state=='unknown'||state==null)&&_lastActive!=null){
        // Report the LAST observation as stale, not current progress.
        onStatus({..._lastActive!, 'playerFresh':false}..remove('playerAgeMs'));
        if(_misses<_recoverySeconds.length){
          _timer=Timer(Duration(seconds:_recoverySeconds[_misses++]),()=>unawaited(refresh()));
        }
        return;
      }
      _pendingRow=null;_deadline?.cancel();_deadline=null;
      onStatus(row);
      if(active(state))_timer=Timer(const Duration(seconds:15),()=>unawaited(refresh()));
    }
  }
  Future<void> refresh()async{
    final id=_command;
    if(_disposed||!_visible||id==null)return;
    _timer?.cancel();
    if(_inFlight){if(_inFlightGeneration!=_generation)_queued=true;return;}
    _inFlight=true;final generation=_generation;_inFlightGeneration=generation;
    try{
      final row=await fetch(id).timeout(const Duration(seconds:6));
      if(!_disposed&&_visible&&generation==_generation&&id==_command){
        _checks++;if(row!=null&&row['status']!='unknown')_observed=true;
        _apply(row??{'status':'unknown'});
      }
    }catch(_){
      if(!_disposed&&_visible&&generation==_generation&&id==_command){_checks++;_apply({'status':'unknown'});}
    }finally{
      _inFlight=false;
      if(_queued){_queued=false;if(!_disposed&&_visible)unawaited(refresh());}
    }
  }
}

/// Reasons are an allowlist, not raw provider errors or addresses.
String playbackStatusText(Map row,String fallback){
  if(row['status']=='launch_unconfirmed')return 'ТВ не подтвердил запуск. Проверьте состояние.';
  if(PlaybackStatusPoll.active(row['status'])&&row['playerFresh']==false){
    final age=row['playerAgeMs'];
    final elapsed=age is num&&age>=0?' (около ${(age/1000).round()} с назад)':'';
    return 'Последний ответ плеера устарел$elapsed. Проверьте просмотр.';
  }
  if(row['status']=='failed'){
    return switch(row['reason']){
      'network'=>'Плеер не получил данные. Проверьте соединение с источником.',
      'decode'=>'ТВ не смог декодировать видео. Выберите совместимый вариант.',
      'access'=>'Доступ к видео недоступен. Проверьте источник.',
      'unsupported'=>'ТВ не поддерживает этот формат. Выберите другой вариант.',
      'timeout'=>'Первый кадр не подтверждён вовремя. Проверьте состояние.',
      'replacement_changed'=>'Текущий просмотр изменился. Выберите видео снова.',
      'player'=>'Плеер сообщил об ошибке. Проверьте просмотр.',
      _=>fallback,
    };
  }
  return fallback;
}
