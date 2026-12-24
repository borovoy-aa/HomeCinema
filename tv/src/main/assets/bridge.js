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
  var media=['loadstart','loadedmetadata','play','playing','pause','waiting','stalled','seeking','seeked','ended','error','resize'];
  media.forEach(function(name){
    document.addEventListener(name,function(e){
      var v=e.target;
      if(!v||v.tagName!=='VIDEO')return;
      trace(3,media.indexOf(name)+1,Math.min(100000,Math.round(v.currentTime||0)),v.error?v.error.code:0);
      if(name==='loadedmetadata'||name==='resize'||name==='playing')trace(4,v.videoWidth||0,v.videoHeight||0,0);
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
  function wait(){
    if(window.Lampa && Lampa.Storage && Lampa.Listener && document.body){
      try{
        if(Lampa.Listener&&Lampa.Listener.follow)Lampa.Listener.follow('activity',function(e){
          var types=['start','stop','archive','destroy','refresh','toggle'];
          trace(2,types.indexOf(e.type)+1);
        });
      }catch(e){}
      next(0);
    }else if(attempts++<320)setTimeout(wait,100);
    else window.hcResult='error';
  }
  setTimeout(wait,100);
}());
