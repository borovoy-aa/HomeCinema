/* NODE01 local search continuation. No external URL, no gateway token. */
(function(w){
'use strict';
function token(){var a=new Uint8Array(16);w.crypto.getRandomValues(a);return Array.from(a,function(x){return ('0'+x.toString(16)).slice(-2);}).join('');}
function valid(s){return typeof s==='string'&&/^[a-f0-9]{32}$/.test(s);}
// Keep the exact selectable URL from one result. Never build a magnet from
// multiple candidates: tracker credentials and other parameters are source-scoped.
function merge(old,added){
  var groups=new Map(),ordered=[];
  function append(row,key,sig){
    if(!groups.has(key))groups.set(key,new Map());
    var group=groups.get(key),entry=group.get(sig);
    if(!entry){entry={row:row,seeds:-1,index:ordered.length};group.set(sig,entry);ordered.push(entry);}
    var n=Number(row.Seeders);if(Number.isFinite(n))entry.seeds=Math.max(entry.seeds,n);
  }
  old.concat(added).forEach(function(row){
    if(!row||typeof row.Title!=='string')return;
    var url=String(row.MagnetUri||row.Link||''),source=Number.isSafeInteger(row.Node01IndexerId)&&row.Node01IndexerId>0?
      'id:'+row.Node01IndexerId:'label:'+String(row.Tracker||'');
    var claimed=String(row.InfoHash||row.infoHash||'').toLowerCase();
    try{
      var u=new URL(url),xt=u.searchParams.getAll('xt');
      if(u.protocol!=='magnet:'||u.hash||u.pathname||u.host||xt.length!==1)throw Error();
      var m=/^urn:btih:([a-f0-9]{40}|[a-z2-7]{32})$/i.exec(xt[0]);
      if(!m||(claimed&&claimed!==m[1].toLowerCase()))throw Error();
      var privateParams=[],trackers=[];
      u.searchParams.forEach(function(value,key){
        if(key==='tr')trackers.push(value);
        else if(key!=='xt'&&key!=='dn')privateParams.push([key,value]);
      });
      append(row,JSON.stringify([source,m[1].toLowerCase(),privateParams.sort()]),JSON.stringify(trackers.sort()));
    }catch(_){
      if(url)append(row,JSON.stringify([source,'exact',url]),'[]');
      else ordered.push({row:row,seeds:-1});
    }
  });
  // A trackerless row contributes a newer seed count only when exactly one
  // compatible richer link exists. Two distinct tracker sets remain choices.
  groups.forEach(function(group){
    var bare=group.get('[]');
    if(!bare||group.size!==2)return;
    group.forEach(function(rich,sig){if(sig==='[]')return;
      rich.seeds=Math.max(rich.seeds,bare.seeds);
      if(bare.index<rich.index){ordered[bare.index]=rich;ordered[rich.index]=null;}else ordered[bare.index]=null;
    });
  });
  return ordered.filter(Boolean).map(function(entry){
    return entry.seeds>=0&&entry.seeds!==Number(entry.row.Seeders)?
      Object.assign({},entry.row,{Seeders:entry.seeds}):entry.row;
  });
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
  function work(){return busy||slots.some(function(s){return valid(s.handle);});}
  function settleTimer(){if(!work())w.clearTimeout(timer);}
  function live(){return !closed&&Date.now()-started<60000&&(!expiry||Date.now()<expiry);}
  var api={
    initial:function(url,map,ok,fail){
      if(closed||sealed||slots.length>=2)return false;
      var parsed;try{parsed=new URL(url,w.location.href);}catch(e){return false;}
      if(parsed.origin!==w.location.origin||parsed.pathname!=='/api/v1/search'||parsed.username||parsed.password)return false;
      var slot={handle:'',notice:'',map:map};slots.push(slot);
      post(parsed.pathname+parsed.search,{'X-Node01-Search-Group':group},28000)
      .then(page).then(function(data){
        if(closed||sealed)return;
        var rows=map(data.rows);
        slot.handle=data.more;slot.notice=typeof data.notice==='string'&&data.notice.length<=320?data.notice:'';
        if(slot.handle&&!expiry)expiry=Math.min(started+60000,Date.now()+45000);
        ok({Results:rows});
      }).catch(function(){if(!closed&&!sealed)fail('NODE01: поиск не ответил');});
      return true;
    },
    seal:function(onExpiry){
      sealed=true;if(!expiry)return;
      timer=w.setTimeout(function(){if(closed||!work())return;slots.forEach(function(s){s.handle='';});if(!closed){message='Срок проверки истёк. Новый поиск — через уточнение запроса.';onExpiry();}},Math.max(0,expiry-Date.now()));
    },
    available:function(){return live()&&slots.some(function(s){return valid(s.handle);});},
    detail:function(){return slots.map(function(s){return s.notice;}).filter(function(n,i,all){return n&&all.indexOf(n)===i;}).join(' ');},
    relevant:function(){return busy||api.available()||!!message||!!api.detail();},
    label:function(){return busy&&live()?'Проверяем оставшиеся ссылки…':api.available()?'Проверить ещё':message;},
    next:function(current,done){
      if(busy||closed||!sealed)return false;
      if(!api.available()){return false;}
      var slot=slots.find(function(s){return valid(s.handle);}),handle=slot.handle;
      slot.handle='';busy=true;message='';
      post('/hc-search-more',{'X-Node01-Search-Group':group,'X-Node01-Search-Handle':handle},12000).then(page)
      .then(function(data){
        if(!live())return;
        var next=merge(current,slot.map(data.rows));
        slot.handle=data.more;slot.notice=typeof data.notice==='string'&&data.notice.length<=320?data.notice:'';
        message='Новых готовых ссылок: '+Math.max(0,next.length-current.length);
        busy=false;settleTimer();done(next);
      }).catch(function(){
        if(!live())return;
        message='Продолжение недоступно. Исходные результаты сохранены.';
        busy=false;settleTimer();done(current);
      }).finally(function(){if(!closed&&busy){busy=false;if(!message)message='Срок проверки истёк.';done(current);}});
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
