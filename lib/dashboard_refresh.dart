/// Snapshot normalization for periodic phone status. Keep semantic thresholds,
/// not a live counter that redraws the entire dashboard on each poll.
Map normalizeDashboardState(Map raw) {
  final result=Map.of(raw);
  for(final k in raw.keys) {
    if(k is! String) continue;
    final value=raw[k];
    if(k.startsWith('seen.')&&value is int) {
      if(value<0) {
        result.remove(k);
      } else {
        result[k]=_ageBucket(value);
      }
    } else if(k.startsWith('link.')&&value is Map) {
      final row=Map.of(value);
      final age=row['profileAge'];
      if(age is int&&age>=0) row['profileAge']=_ageBucket(age);
      result[k]=row;
    } else if(k.startsWith('playback.')&&value is Map) {
      // The gateway removes expired evidence. Its increasing age is not shown
      // on the dashboard and must not trigger a redraw every status poll.
      result[k]=Map.of(value)..remove('ageMs');
    } else if(k=='health'&&value is Map) {
      final health=Map.of(value);
      final age=health['sampleAgeSec'];
      if(age is int&&age>=0) health['sampleAgeSec']=(age~/15)*15;
      result[k]=health;
    }
  }
  return result;
}
int _ageBucket(int age)=>age>150?151:age>=120?120:age>=60?60:0;

/// Method channel recreates nested maps/lists even when content is unchanged.
/// Value equality avoids scheduling a Flutter build for those identities.
/// Unknown/deep values compare conservatively (redraw rather than hide data).
bool dashboardDataEqual(Object? left,Object? right,[int depth=0]) {
  if(identical(left,right))return true;
  if(depth>=12)return false;
  if(left is Map&&right is Map) {
    if(left.length!=right.length)return false;
    for(final key in left.keys) {
      if(!right.containsKey(key)||!dashboardDataEqual(left[key],right[key],depth+1))return false;
    }
    return true;
  }
  if(left is List&&right is List) {
    if(left.length!=right.length)return false;
    for(var i=0;i<left.length;i++){
      if(!dashboardDataEqual(left[i],right[i],depth+1))return false;
    }
    return true;
  }
  return left==right;
}

/// Suppress changes to information rendered only inside a different tab. Keep
/// the full current snapshot in the owner; entering the tab reads fresh data.
bool dashboardVisibleEqual(Map left,Map right,{required bool showHealth,required bool showWifi}) {
  bool hidden(Object? key)=>key=='freeMb'||!showHealth&&key=='health'||
      !showWifi&&(key=='wifiFrequency'||key=='wifiRssi'||key=='wifiLink');
  for(final key in left.keys) {
    if(hidden(key))continue;
    if(!right.containsKey(key)||!dashboardDataEqual(left[key],right[key]))return false;
  }
  for(final key in right.keys) {
    if(!hidden(key)&&!left.containsKey(key))return false;
  }
  return true;
}
