/* NODE01 local search continuation. No external URL, no gateway token. */
(function(w){
'use strict';
function token(){var a=new Uint8Array(16);w.crypto.getRandomValues(a);return Array.from(a,function(x){return ('0'+x.toString(16)).slice(-2);}).join('');}
function valid(s){return typeof s==='string'&&/^[a-f0-9]{32}$/.test(s);}
function merge(old,added){
  var out=[],keys=new Map();
  old.concat(added).forEach(function(row){
    if(!row||typeof row.Title!=='string')return;
    var url=String(row.MagnetUri||row.Link||''),hash=String(row.InfoHash||row.infoHash||'');
    var m=url.match(/[?&]xt=urn(?::|%3a)btih(?::|%3a)([a-z0-9]+)(?:&|$)/i);
    if(!hash&&m)hash=m[1];
    var key=/^(?:[a-f0-9]{40}|[a-z2-7]{32})$/i.test(hash)?'h:'+hash.toLowerCase():url?'u:'+url:'';
    if(!key){out.push(row);return;}
    if(!keys.has(key)){keys.set(key,out.length);out.push(row);}
    else if(Number(row.Seeders)>Number(out[keys.get(key)].Seeders))out[keys.get(key)]=row;
  });
  return out;
}
function create(){
  if(!w.node01SearchMoreReady||!w.crypto||!w.crypto.getRandomValues||!w.AbortController||!w.fetch)return null;
  var group=token(),started=Date.now(),slots=[],controllers=[],closed=false,sealed=false,busy=false,message='',expiry=0,timer;
  function post(path,headers,timeout){
    var controller=new w.AbortController();controllers.push(controller);
    var t=w.setTimeout(function(){controller.abort();},timeout);
    return w.fetch(path,{method:'GET',headers:headers,cache:'no-store',credentials:'omit',signal:controller.signal})
    .then(function(r){if(!r.ok)throw Error('unavailable');return r.json();})
    .finally(function(){w.clearTimeout(t);controllers=controllers.filter(function(c){return c!==controller;});});
  }
  function page(data){
    if(!data||!Array.isArray(data.rows)||data.rows.length>20000||typeof data.more!=='string'||(data.more&&!valid(data.more)))throw Error('invalid');
    return data;
  }
  function live(){return !closed&&Date.now()-started<60000&&(!expiry||Date.now()<expiry);}
  var api={
    initial:function(url,map,ok,fail){
      if(closed||sealed||slots.length>=2)return false;
      var parsed;try{parsed=new URL(url,w.location.href);}catch(e){return false;}
      if(parsed.origin!==w.location.origin||parsed.pathname!=='/api/v1/search'||parsed.username||parsed.password)return false;
      var slot={handle:'',map:map};slots.push(slot);
      post(parsed.pathname+parsed.search,{'X-Node01-Search-Group':group},28000)
      .then(page).then(function(data){
        if(closed||sealed)return;
        var rows=map(data.rows);
        slot.handle=data.more;
        if(slot.handle&&!expiry)expiry=Math.min(started+60000,Date.now()+45000);
        ok({Results:rows});
      }).catch(function(){if(!closed&&!sealed)fail('NODE01: поиск не ответил');});
      return true;
    },
    seal:function(onExpiry){
      sealed=true;if(!expiry)return;
      timer=w.setTimeout(function(){slots.forEach(function(s){s.handle='';});if(!closed){message='Срок проверки истёк. Новый поиск — через уточнение запроса.';onExpiry();}},Math.max(0,expiry-Date.now()));
    },
    available:function(){return live()&&slots.some(function(s){return valid(s.handle);});},
    relevant:function(){return busy||api.available()||!!message;},
    label:function(){return busy?'Проверяем оставшиеся ссылки…':api.available()?'Проверить ещё':message;},
    next:function(current,done){
      if(busy||closed||!sealed)return false;
      if(!api.available()){message='Срок проверки истёк. Выполните новый поиск.';done(current);return false;}
      var slot=slots.find(function(s){return valid(s.handle);}),handle=slot.handle;
      slot.handle='';busy=true;message='';
      post('/hc-search-more',{'X-Node01-Search-Group':group,'X-Node01-Search-Handle':handle},12000).then(page)
      .then(function(data){
        if(!live())return;
        var next=merge(current,slot.map(data.rows));
        slot.handle=data.more;
        message='Новых готовых ссылок: '+Math.max(0,next.length-current.length);
        busy=false;done(next);
      }).catch(function(){
        if(closed)return;
        message='Продолжение недоступно. Исходные результаты сохранены.';
        busy=false;done(current);
      }).finally(function(){if(!closed&&busy){busy=false;message='Срок проверки истёк.';done(current);}});
      return true;
    },
    close:function(){
      if(closed)return;closed=true;w.clearTimeout(timer);
      controllers.slice().forEach(function(c){c.abort();});slots=[];
      // A late cancellation is restricted to that exact group inside native.
      if(sealed||controllers.length)w.fetch('/hc-search-clear',{method:'GET',headers:{'X-Node01-Search-Group':group},cache:'no-store',credentials:'omit'}).catch(function(){});
    }
  };
  return api;
}
w.Node01SearchMore={create:create,merge:merge};
})(window);
