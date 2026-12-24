(function () {
  'use strict';
  window.hcNativeExit=function(){
    if(window.HomeCinemaExit && typeof window.HomeCinemaExit.exit==='function'){
      window.HomeCinemaExit.exit();
    }else{
      window.location.assign('homecinema://exit');
    }
  };
  function trace(type,a,b,c){
    try{if(window.Node01Trace)window.Node01Trace.event(type,a||0,b||0,c||0);}catch(e){}
  }
  var actions=['main','movie','tv','search','favorite','history','settings','play','online','torrent','book','like','back'];
  document.addEventListener('click',function(e){
    var el=e.target&&e.target.closest?e.target.closest('[data-action],button,.selector'):null;
    if(!el){trace(1,0);return;}
    var a=el.getAttribute('data-action')||'';
    trace(1,actions.indexOf(a)+1,el.tagName==='BUTTON'?1:0);
  },true);
  // Event-driven playback diagnostics: no timer, no video URL or title.
  // Weak keys avoid keeping removed players alive after a quality switch.
  var playbackStates=new WeakMap(), pendingQuality=0;
  function playbackState(v){
    var state=playbackStates.get(v);
    if(!state){state={started:false,wait:null,reason:0,width:0,height:0};playbackStates.set(v,state);}
    return state;
  }
  function nowMs(){return typeof performance!=='undefined'?performance.now():Date.now();}
  function beginWait(state,reason){
    if(state.wait===null){state.wait=nowMs();state.reason=reason;trace(6,reason,0,1);}
  }
  function endWait(state,phase){
    if(state.wait!==null){
      trace(6,state.reason,Math.max(0,Math.min(100000,Math.round(nowMs()-state.wait))),phase);
      state.wait=null;state.reason=0;
    }
  }
  var media=['loadstart','loadedmetadata','play','playing','pause','waiting','stalled','seeking','seeked','ended','error','resize'];
  media.forEach(function(name){
    document.addEventListener(name,function(e){
      var v=e.target;
      if(!v||v.tagName!=='VIDEO')return;
      trace(3,media.indexOf(name)+1,Math.min(100000,Math.round(v.currentTime||0)),v.error?v.error.code:0);
      var state=playbackState(v);
      if(name==='loadstart'){endWait(state,3);state.started=false;state.width=0;state.height=0;beginWait(state,1);}
      if(name==='waiting'||name==='stalled')beginWait(state,state.started?2:1);
      if(name==='seeking'&&state.started)beginWait(state,3);
      if(name==='playing'){
        endWait(state,2);state.started=true;
        // Only after an explicit quality selection; report the decoded frame,
        // not a provider label. Cropped widescreen content is not falsely flagged.
        if(pendingQuality>0&&v.videoWidth>0&&v.videoHeight>0){
          var requested=pendingQuality;pendingQuality=0;
          if(v.videoHeight<requested*0.85&&v.videoWidth<requested*16/9*0.85){
            try{if(window.Lampa&&Lampa.Noty)Lampa.Noty.show('Сейчас '+v.videoWidth+'×'+v.videoHeight+' · выбрано '+requested+'p');}catch(e){}
          }
        }
      }
      if(name==='pause'||name==='ended'||name==='error')endWait(state,3);
      if(name==='loadedmetadata'||name==='resize'||name==='playing'){
        var width=v.videoWidth||0,height=v.videoHeight||0;
        if(width>0&&height>0&&(width!==state.width||height!==state.height)){
          trace(4,width,height,0);state.width=width;state.height=height;
        }
      }
    },true);
  });
  window.addEventListener('error',function(){trace(5,1);});
  window.addEventListener('unhandledrejection',function(){trace(5,2);});
  var c=window.hcProfile||{}, s=window.localStorage, errors=0;
  delete window.hcProfile;
  function set(k,v){
    s.setItem(k,String(v));
    if(s.getItem(k)!==String(v))errors++;
  }
  if(!s.getItem('language'))set('language','ru');
  if(typeof c.rev==='number'){
    set('torrserver_url',c.torr||'');
    set('torrserver_use_link','one');
    set('torrserver_auth',!!c.pass);
    set('torrserver_login',c.pass?'home':'');
    set('torrserver_password',c.pass||'');
    set('parser_use',!!c.parser);
    set('parser_use_link','one');
    set('parser_torrent_type','prowlarr');
    set('prowlarr_url',c.parser?location.origin:'');
    set('prowlarr_key','');
    // Managed relay may wait for upstream sources and resolve public torrent metadata.
    if(c.parser && !(Number(s.getItem('parse_timeout'))>=30)) set('parse_timeout','30');
  }
  var attempts=0, scripts=(c.plugins||[]).slice();
  if(c.online)scripts.push({managedOnline:true});
  function next(i){
    if(i===scripts.length){window.hcResult=errors?'error':'ok';return;}
    var node=document.createElement('script');
    function recordError(e){if(e.filename===node.src)errors++;}
    window.addEventListener('error',recordError);
    function done(){window.removeEventListener('error',recordError);next(i+1);}
    node.onload=done;
    node.onerror=function(){errors++;done();};
    node.src=scripts[i].managedOnline?'/hc-online/online.js':'/addon/'+i+'?v='+c.rev;
    document.body.appendChild(node);
  }
  var diagnosticAdded=false;
  function addDiagnosticMenu(){
    if(diagnosticAdded||!Lampa.Menu||!Lampa.Menu.addButton)return;
    diagnosticAdded=true;
    if(c.diagnosticMedia)Lampa.Menu.addButton('<span>01</span>','NODE01 · Проверка видео',function(){
      var q={360:location.origin+'/hc-diag/360.m3u8',1080:location.origin+'/hc-diag/1080.m3u8',2160:location.origin+'/hc-diag/2160.m3u8'};
      Lampa.Menu.close();
      Lampa.Player.play({title:'NODE01 — тест без звука',url:q[360],quality:q,launch_player:'lampa',hls_type:'hlsjs'});
    });
    if(window.Node01Diagnostics&&typeof window.Node01Diagnostics.profileStatus==='function'){
      Lampa.Menu.addButton('<span>01</span>','NODE01 · Настройка',function(){
        Lampa.Menu.close();
        window.Node01Diagnostics.profileStatus();
      });
    }
    if(window.Node01Diagnostics&&typeof window.Node01Diagnostics.lanTest==='function'){
      Lampa.Menu.addButton('<span>01</span>','NODE01 · Скорость сети (локальная)',function(){
        Lampa.Menu.close();
        window.Node01Diagnostics.lanTest();
      });
    }
  }
  function wait(){
    if(window.Lampa && Lampa.Storage && Lampa.Listener && document.body){
      try{
        if(window.appready)addDiagnosticMenu();
        else Lampa.Listener.follow('app',function(e){if(e.type==='ready')addDiagnosticMenu();});
        if(Lampa.Listener&&Lampa.Listener.follow)Lampa.Listener.follow('activity',function(e){
          var types=['start','stop','archive','destroy','refresh','toggle'];
          trace(2,types.indexOf(e.type)+1);
        });
        if(Lampa.PlayerPanel&&Lampa.PlayerPanel.listener)Lampa.PlayerPanel.listener.follow('quality',function(e){
          var label=String(e.name||'').trim().toLowerCase();
          var n=/^[0-9]{3,4}p?$/.test(label)?parseInt(label,10):label==='4k'?2160:0;
          pendingQuality=n>0&&n<=4320?n:0;trace(7,pendingQuality,0,0);
        });
        if(Lampa.Player&&Lampa.Player.listener)['create','start','ready','destroy','external'].forEach(function(phase,i){
          Lampa.Player.listener.follow(phase,function(){if(phase==='create'||phase==='destroy'||phase==='external')pendingQuality=0;trace(8,i+1,0,0);});
        });
      }catch(e){}
      next(0);
    }else if(attempts++<320)setTimeout(wait,100);
    else window.hcResult='error';
  }
  setTimeout(wait,100);
}());
