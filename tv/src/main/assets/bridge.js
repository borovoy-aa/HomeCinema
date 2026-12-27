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
  // Only enums/status/flags reach the native journal. No source URL, token or headers.
  function hlsFailure(data){
    var detail=String(data.details||'');
    if(detail==='manifestLoadError')return 1;
    if(detail==='manifestLoadTimeOut')return 2;
    if(detail==='manifestParsingError'||detail==='manifestIncompatibleCodecsError')return 3;
    if(/^(level|audioTrack|subtitleTrack)LoadError$/.test(detail))return 4;
    if(/^(level|audioTrack|subtitleTrack)LoadTimeOut$/.test(detail))return 5;
    if(detail==='fragLoadError')return 6;
    if(detail==='fragLoadTimeOut')return 7;
    if(/^(key|keySystem)/.test(detail))return 8;
    if(/^buffer/.test(detail))return 9;
    if(data.type==='mediaError'||/^frag(Parsing|Decrypt)/.test(detail))return 10;
    return 11;
  }
  function hlsStatus(data){
    var options=[data.response&&data.response.code,data.networkDetails&&data.networkDetails.status];
    for(var i=0;i<options.length;i++){
      var status=Number(options[i]);
      if(Number.isInteger(status)&&status>=100&&status<=599)return status;
    }
    return 0;
  }
  function hlsCrossOrigin(data,src){
    var url=(data.response&&data.response.url)||(data.context&&data.context.url)||(data.frag&&data.frag.url)||data.url||src;
    try{return new URL(url,location.href).origin!==location.origin?2:0;}catch(e){return 0;}
  }
  window.hcMediaFormat=function(src,hint){
    var path;
    try{path=decodeURIComponent(new URL(src,location.href).pathname);}catch(e){return '';}
    if(/\.m3u8$/i.test(path))return 'hls';
    if(/\.mpd$/i.test(path))return 'dash';
    if(/\.(mp4|m4v|mkv|webm|avi|mov|flv|wmv|ts|mpeg|mpg)$/i.test(path))return 'direct';
    return hint==='hls'?'hls':'';
  };
  window.hcHlsErrorMessage=function(data){
    var stage=hlsFailure(data),status=hlsStatus(data);
    if(status===401||status===403)return 'HLS: источник отказал в доступе (HTTP '+status+').';
    if(status===404||status===410)return 'HLS: ресурс недоступен (HTTP '+status+').';
    if(stage===2||stage===5||stage===7)return 'HLS: источник не ответил вовремя.';
    if(stage===3)return 'HLS: источник вернул некорректный или неподдерживаемый манифест.';
    if(stage===8)return 'HLS: ошибка доступа к ключу или защищённому потоку.';
    if(stage===9)return 'HLS: ошибка буферизации.';
    if(stage===10)return 'HLS: ошибка обработки видео.';
    if(stage===1||stage===4||stage===6){
      var label=stage===1?'манифест':stage===4?'плейлист':'сегмент';
      return status?'HLS: не загружен '+label+' (HTTP '+status+').':'HLS: не загружен '+label+'; браузер не сообщил HTTP-статус. Возможна ошибка сети, CORS или TLS.';
    }
    return 'HLS: ошибка воспроизведения.';
  };
  window.hcHlsObserve=function(hls,src,parser){
    var events=window.Hls&&Hls.Events;
    if(!events||!hls||typeof hls.on!=='function')return;
    var errors=Object.create(null),success=Object.create(null),count=0;
    observeContentHls(hls,src,parser,events);
    hls.on(events.ERROR,function(_,data){
      if(!data)return;
      var stage=hlsFailure(data),status=hlsStatus(data),flags=(data.fatal?1:0)|hlsCrossOrigin(data,src)|(parser?4:0);
      var key=stage+':'+status+':'+flags, now=Date.now();
      if(count>=12||(errors[key]!==undefined&&now-errors[key]<2000))return;
      count++;errors[key]=now;trace(9,stage,status,flags);
    });
    [[events.MANIFEST_LOADED,1],[events.LEVEL_LOADED,2],[events.FRAG_LOADED,3]].forEach(function(item){
      if(!item[0])return;
      hls.on(item[0],function(_,data){
        if(success[item[1]])return;
        success[item[1]]=true;data=data||{};
        trace(10,item[1],hlsStatus(data),hlsCrossOrigin(data,src)|(parser?4:0));
      });
    });
  };
  // Playback content path (preroll does not use this entrypoint).
  // enum engine: 1 HTML, 2 hls.js, 3 HLS parser, 4 DASH, 5 TS, 6 embedded.
  // format: 0 unknown, 1 direct, 2 HLS, 3 DASH. Flags: cross-origin=1,
  // HTTPS=2, headers supplied=4, online=8, format hint=16, invalid URL=32.
  window.hcPlaybackRoute=function(engine,src,format,data,video,explicitContent){
    var flags=0;
    try{
      var u=new URL(src,location.href);
      if(u.origin!==location.origin)flags|=1;
      if(u.protocol==='https:')flags|=2;
    }catch(e){flags|=32;}
    if(data&&data.headers&&typeof data.headers==='object'&&Object.keys(data.headers).length)flags|=4;
    if(data&&data.isonline)flags|=8;
    if(data&&data.node01_media_format==='hls')flags|=16;
    trace(11,engine,({direct:1,hls:2,dash:3})[format]||0,flags);
    diagnosticRoute(src,format,data);
    observeContentRoute(engine,src,format,data,video,explicitContent);
  };
  window.hcVideoError=function(error){
    var code=Number(error&&error.code)||0,msg=String(error&&error.message||'').toLowerCase(),kind=0;
    if(/cors|cross.origin|access.control|not allowed/.test(msg))kind=1;
    else if(/certificate|ssl|tls|mixed.content|secure/.test(msg))kind=2;
    else if(/network|connection|dns|http|status/.test(msg))kind=3;
    else if(/decode|decoder|codec|demux/.test(msg))kind=4;
    else if(/unsupported|not supported|no supported|format/.test(msg))kind=5;
    trace(12,Math.max(0,Math.min(4,Math.round(code))),kind,0);
    if(code===4)return 'Источник не предоставил воспроизводимое видео (код 4). Возможна ошибка доступа, сети или неподдерживаемый формат.';
    if(code===3)return 'Телевизор не смог декодировать видео (код 3).';
    if(code===2)return 'Соединение с источником прервано (код 2).';
    return 'Ошибка воспроизведения.';
  };
  // Exactly one explicit fixed local check. 'playing' and a media clock alone
  // are not frame evidence. Never send URL, film, overlay, or source metadata.
  var diagnosticTrial=null;
  function diagnosticFinish(trial,code,frames){
    if(!trial||trial!==diagnosticTrial)return;
    diagnosticTrial=null;
    try{if(trial.video&&trial.callback!==null&&typeof trial.video.cancelVideoFrameCallback==='function')
      trial.video.cancelVideoFrameCallback(trial.callback);}catch(e){}
    try{if(window.Node01Diagnostics)window.Node01Diagnostics.videoResult(trial.sequence,code,frames||0);}catch(e){}
  }
  window.hcStopDiagnosticVideo=function(sequence){
    var trial=diagnosticTrial;if(!trial||trial.sequence!==sequence)return;
    diagnosticTrial=null;
    try{if(trial.video&&trial.callback!==null&&typeof trial.video.cancelVideoFrameCallback==='function')
      trial.video.cancelVideoFrameCallback(trial.callback);}catch(e){}
  };
  function diagnosticRoute(src,format,data){
    var trial=diagnosticTrial;if(!trial)return;
    if(src!==location.origin+'/hc-diag/'+trial.height+'.m3u8'||format!=='hls'||!data||data.node01_diag_sequence!==trial.sequence){
      diagnosticFinish(trial,5,0);return;
    }
    trial.armed=true;
  }
  function genuineVideo(trial,v){
    try{return trial===diagnosticTrial&&trial.armed&&v===Lampa.PlayerVideo.video()&&document.contains(v)&&
      v.videoHeight===trial.height&&v.videoWidth===trial.height*16/9&&!v.paused&&!v.seeking&&v.readyState>=2;}
    catch(e){return false;}
  }
  function decodedFrames(v){
    try{
      if(typeof v.getVideoPlaybackQuality==='function'){
        var q=v.getVideoPlaybackQuality();
        if(Number.isFinite(q.totalVideoFrames)&&Number.isFinite(q.droppedVideoFrames))
          return Math.max(0,q.totalVideoFrames-q.droppedVideoFrames);
      }
      if(Number.isFinite(v.webkitDecodedFrameCount))return Math.max(0,v.webkitDecodedFrameCount);
    }catch(e){}
    return null;
  }
  function frameCallback(trial,v){
    function frame(_,meta){
      trial.callback=null;
      if(trial!==diagnosticTrial||trial.video!==v||Date.now()-trial.started>32000)return;
      if(genuineVideo(trial,v)&&Number.isFinite(meta.mediaTime)&&Number.isFinite(meta.presentedFrames)){
        if(trial.frameTime===null){
          trial.frameTime=meta.mediaTime;trial.frames=meta.presentedFrames;
          if(trial.benchmark)trial.firstMs=Math.max(0,Math.round(performance.now()-trial.benchmarkStart));
        }else if(meta.mediaTime>trial.frameTime&&meta.presentedFrames>trial.frames){
          var count=Math.min(10000,meta.presentedFrames-trial.frames+1);
          if(trial.benchmark){trial.proof=count;return;}
          diagnosticFinish(trial,1,count);return;
        }
      }
      if(trial===diagnosticTrial)trial.callback=v.requestVideoFrameCallback(frame);
    }
    trial.callback=v.requestVideoFrameCallback(frame);
  }
  function diagnosticMediaEvent(name,v){
    var trial=diagnosticTrial;
    if(!trial||!trial.armed)return;
    if(name==='error'&&v===Lampa.PlayerVideo.video()){diagnosticFinish(trial,3,0);return;}
    if(name==='seeking'&&trial.video===v){diagnosticFinish(trial,4,0);return;}
    if(trial.benchmark&&trial.video&&trial.video!==v&&name==='playing'){diagnosticFinish(trial,4,0);return;}
    if(trial.benchmark&&trial.video===v){
      // A full clip observation is not the ordinary two-frame proof.
      // No timer or repeated outbound requests. User seeks/pauses invalidate it.
      if(v.playbackRate!==1||name==='loadstart'||name==='pause'&&!v.ended){diagnosticFinish(trial,4,0);return;}
      if(name==='waiting'&&trial.firstMs>=0&&!v.paused&&trial.waitSince===null&&v.currentTime<5.8){
        trial.waitSince=performance.now();trial.stalls++;
      }
      if(name==='playing'&&trial.waitSince!==null){
        trial.waitMs+=performance.now()-trial.waitSince;trial.waitSince=null;
      }
      if(name==='ended'){
        if(trial.proof<2||trial.waitSince!==null||!v.ended||v.currentTime<5.8||v.duration<5.9||v.duration>6.2||v.videoHeight!==360){
          diagnosticFinish(trial,4,0);return;
        }
        diagnosticTrial=null;
        try{window.Node01Diagnostics.benchmarkVideoResult(trial.sequence,trial.proof,trial.firstMs,trial.stalls,Math.round(trial.waitMs));}catch(e){}
        return;
      }
    }
    if(!genuineVideo(trial,v))return;
    if(trial.video&&trial.video!==v){diagnosticFinish(trial,4,0);return;}
    if(name==='playing'||name==='timeupdate'){
      if(!trial.video){
        trial.video=v;trial.baseTime=v.currentTime;trial.baseFrames=decodedFrames(v);
        if(trial.benchmark&&(typeof v.requestVideoFrameCallback!=='function'||typeof performance==='undefined'||v.currentTime>0.5||v.playbackRate!==1)){
          diagnosticFinish(trial,4,0);return;
        }
        if(typeof v.requestVideoFrameCallback==='function'){
          try{frameCallback(trial,v);}catch(e){diagnosticFinish(trial,4,0);}
        }
      }
      // A bounded fallback for older TV WebView; separate from presented frames.
      if(typeof v.requestVideoFrameCallback!=='function'&&name==='timeupdate'&&trial.baseFrames!==null&&
          v.currentTime-trial.baseTime>=0.2){
        var count=decodedFrames(v);
        if(count!==null&&count-trial.baseFrames>=2)diagnosticFinish(trial,2,Math.min(10000,count-trial.baseFrames));
      }
    }
  }
  // Ordinary ONLINE content, distinct from the explicit synthetic sample.
  // Only the pinned post-Preroll path supplies explicitContent and its media
  // element. Parser/DASH/TS/external/unknown routes do not provide proof here.
  // URLs only stay in JS memory for equality; native sees numeric evidence.
  // An owner command is distinct from ordinary browsing and from an ad.
  // Exact command token travels only in the locally invoked player data;
  // proof uses the existing post-preroll route and decoded-frame observer.
  var ownerOnline=null;
  function resetOwnerRate(owner){
    owner.skipBuffer=true;owner.rateEpoch++;owner.rateFrom=Math.round(nowMs());owner.rateSeen.clear();owner.rateWindow=null;owner.rateDone=[];
  }
  function declaredBps(attrs,name){
    var raw=attrs&&attrs[name];
    if(typeof raw!=='number'&&typeof raw!=='string')return 0;
    if(!/^[0-9]{1,9}$/.test(String(raw)))return 0;
    var n=Number(raw);return Number.isSafeInteger(n)&&n>0&&n<=500000000?n:0;
  }
  function ownerRendition(owner,hls,level){
    if(!Number.isInteger(level)||level<0||level>127)return;
    var rendition=hls.levels&&hls.levels[level],attrs=rendition&&rendition.attrs;
    var average=declaredBps(attrs,'AVERAGE-BANDWIDTH'),peak=declaredBps(attrs,'BANDWIDTH');
    if(average&&peak&&average>peak){average=0;peak=0;}
    if(owner.rateLevel===level&&owner.rateAverage===average&&owner.ratePeak===peak)return;
    owner.rateLevel=level;owner.rateAverage=average;owner.ratePeak=peak;resetOwnerRate(owner);
    // Update immediately after a switch, even before three new windows exist.
    var v=owner.trial&&owner.trial.video;
    if(owner.proven&&ownerMatch(owner,v))ownerReport(owner,v.paused?'paused':'playing',v,true,'');
  }
  // Evidence of a complete main media fragment is independent of rate timing.
  function completeMainFragment(data){
    if(!data||data.part||!data.frag)return;
    // In the pinned hls.js FRAG_LOADED callback, loader stats are on
    // the fragment itself, not on the event. Hls.js may transfer its
    // completed ArrayBuffer to a demux worker before this listener runs.
    // An actually detached buffer is safe only with exact positive
    // completed loader counts; other empty or mismatched payloads aren't.
    var f=data.frag,stats=f.stats||data.stats,payload=data.payload;
    if(!stats||!payload)return;
    if(payload.byteLength!==stats.loaded){
      if(payload.byteLength!==0||stats.total!==stats.loaded||stats.loaded<=0)return;
      try{ArrayBuffer.prototype.slice.call(payload,0,0);return;}catch(e){
        if(Object.prototype.toString.call(payload)!=='[object ArrayBuffer]')return;
      }
    }
    if(f.type!=='main'||!Number.isInteger(f.sn)||f.sn<0||!Number.isInteger(f.level)||f.level<0||
       f.bitrateTest||stats.aborted||!Number.isInteger(stats.loaded)||stats.loaded<=0||stats.loaded>134217728||
       !Number.isInteger(stats.total)||stats.total<0||(stats.total!==0&&stats.total!==stats.loaded))return;
    return stats;
  }
  function ownerRate(owner,data){
    if(!owner||owner!==ownerOnline)return;
    var stats=completeMainFragment(data);
    if(!stats)return;
    var f=data.frag,loading=stats.loading||{};
    if(f.level!==owner.rateLevel||!Number.isFinite(loading.start)||!Number.isFinite(loading.end))return;
    var start=Math.round(loading.start),end=Math.round(loading.end);
    if(start<owner.rateFrom||end<=start||end-start>10000||end>nowMs()+10)return;
    var id=f.level+':'+f.sn;
    if(owner.rateSeen.has(id))return;
    if(owner.rateSeen.size>=128)owner.rateSeen.delete(owner.rateSeen.keys().next().value);
    owner.rateSeen.add(id);
    var r=owner.rateWindow;
    if(r&&(start<r.last||start-r.last>1000||end-r.first>10000)){owner.rateWindow=null;r=null;}
    if(!r)r=owner.rateWindow={first:start,last:start,bytes:0,active:0};
    r.last=end;r.bytes+=stats.loaded;r.active+=end-start;
    if(r.active>=1000){
      owner.rateDone.push(r);if(owner.rateDone.length>3)owner.rateDone.shift();owner.rateWindow=null;
    }
  }
  // Only an observation of contiguous media time from the exact program.
  // Do not sum disconnected ranges, assume total duration, or change cache/ABR.
  function ownerForwardBuffer(owner,v){
    if(owner.skipBuffer){owner.skipBuffer=false;return -1;}
    if(!owner.proven||!ownerMatch(owner,v)||v.seeking)return -1;
    try{
      var t=v.currentTime,ranges=v.buffered,n=ranges&&ranges.length;
      if(!Number.isFinite(t)||t<0||!Number.isInteger(n)||n<0||n>128)return -1;
      for(var i=0;i<n;i++){
        var a=ranges.start(i),b=ranges.end(i);
        if(!Number.isFinite(a)||!Number.isFinite(b)||a<0||b<a)return -1;
        if(a<=t&&t<=b){
          var end=Number.isFinite(v.duration)&&v.duration>=t?Math.min(b,v.duration):b;
          var remaining=Math.floor((end-t)*1000);
          return Number.isFinite(remaining)&&remaining>=0&&remaining<=86400000?remaining:-1;
        }
      }
      return 0;
    }catch(e){return -1;}
  }
  function ownerRateSnapshot(owner,v,frame){
    var now=Math.round(nowMs());
    owner.rateDone=owner.rateDone.filter(r=>now>=r.last&&now-r.last<=60000&&now-r.first<=70000);
    var windows=owner.rateDone.map(r=>[r.bytes,r.active,now-r.first,now-r.last].join(':')).join(',');
    return ['v2',owner.rateEpoch,owner.rateAverage,owner.ratePeak,frame?ownerForwardBuffer(owner,v):-1].join(':')+';'+windows;
  }
  function ownerReport(owner,state,v,frame,reason){
    if(!owner||ownerOnline!==owner)return;
    var pos=v&&isFinite(v.currentTime)?Math.max(0,Math.min(86400000,Math.round(v.currentTime*1000))):0;
    var dur=v&&isFinite(v.duration)?Math.max(0,Math.min(86400000,Math.round(v.duration*1000))):0;
    if(dur>0)pos=Math.min(pos,dur);
    var h=frame&&v?Math.round(v.videoHeight||0):0;if(h<64||h>4320)h=0;
    try{window.Node01Diagnostics.ownerOnlineResult(owner.token,state,pos,dur,h,frame?1:0,reason||'',ownerRateSnapshot(owner,v,frame));}catch(e){}
    owner.last=nowMs();
    if(state==='ended'||state==='failed'){clearTimeout(owner.timer);clearTimeout(owner.heartbeat);if(owner.control){clearTimeout(owner.control.timer);owner.control=null;}ownerOnline=null;}
  }
  function ownerMatch(owner,v){
    var trial=owner&&owner.trial;
    if(!trial||!v||v!==trial.video)return false;
    try{
      if(v!==Lampa.PlayerVideo.video()||!document.contains(v))return false;
      return trial.kind===1?new URL(v.currentSrc,location.href).href===trial.source:
        trial.hls!==null&&trial.hls.media===v&&/^blob:/.test(v.currentSrc||'');
    }catch(e){return false;}
  }
  function ownerHeartbeat(owner){
    if(ownerOnline!==owner||!owner.proven)return;
    var v=owner.trial&&owner.trial.video;
    if(!ownerMatch(owner,v)){ownerReport(owner,'failed',null,false,'player');return;}
    if(v.ended){ownerReport(owner,'ended',v,true,'');return;}
    if(v.error){ownerReport(owner,'failed',v,false,'player');return;}
    if(v.paused||nowMs()-owner.last>=15000)ownerReport(owner,v.paused?'paused':'playing',v,true,'');
    if(ownerOnline===owner)owner.heartbeat=setTimeout(function(){ownerHeartbeat(owner);},15000);
  }
  function ownerControlDone(owner,applied,v){
    if(!owner||owner!==ownerOnline||!owner.control)return;
    var c=owner.control;owner.control=null;clearTimeout(c.timer);
    if(applied&&ownerMatch(owner,v))ownerReport(owner,v.paused?'paused':'playing',v,true,'');
    else applied=false;
    try{window.Node01Diagnostics.ownerOnlineControlResult(owner.token,c.id,applied?1:0);}catch(e){}
  }
  window.hcOwnerOnlineControl=function(token,id,operation,position){
    var owner=ownerOnline,v=owner&&owner.trial&&owner.trial.video;
    if(!owner||!owner.proven||owner.token!==token||owner.control||!ownerMatch(owner,v)||
       !/^[0-9a-f]{32}$/.test(id)||!['play','pause','seek'].includes(operation)||
       !Number.isInteger(position)||position<0||position>86400000)return false;
    if(operation!=='seek'&&position!==0)return false;
    if(operation==='seek'&&(!isFinite(v.duration)||v.duration<=0||position>v.duration*1000))return false;
    var c={id:id,operation:operation,target:position,timer:null};owner.control=c;
    c.timer=setTimeout(function(){if(owner.control===c)ownerControlDone(owner,false,v);},6500);
    try{
      if(operation==='pause'){if(!v.paused)v.pause();if(v.paused)ownerControlDone(owner,true,v);}
      else if(operation==='play'){
        if(!v.paused)ownerControlDone(owner,true,v);
        else{var promise=v.play();if(promise&&promise.catch)promise.catch(function(){if(owner.control===c)ownerControlDone(owner,false,v);});}
      }else v.currentTime=position/1000;
      return true;
    }catch(e){ownerControlDone(owner,false,v);return false;}
  };
  function ownerMediaEvent(name,v){
    var owner=ownerOnline;if(!owner||!owner.proven||!ownerMatch(owner,v))return;
    if(name==='seeking'){resetOwnerRate(owner);ownerReport(owner,v.paused?'paused':'playing',v,true,'');}
    if(['waiting','stalled','playing','pause','seeking','seeked'].includes(name)){
      try{window.Node01Diagnostics.ownerOnlineTiming(owner.token,name,v.paused?1:0);}catch(e){}
    }
    var c=owner.control;
    if(c&&((c.operation==='pause'&&name==='pause'&&v.paused)||
        (c.operation==='play'&&name==='playing'&&!v.paused)||
        (c.operation==='seek'&&name==='seeked'&&Math.abs(v.currentTime*1000-c.target)<=5000))){
      ownerControlDone(owner,true,v);return;
    }
    if(name==='ended'){if(c)ownerControlDone(owner,false,v);ownerReport(owner,'ended',v,true,'');}
    else if(name==='error'){if(c)ownerControlDone(owner,false,v);ownerReport(owner,'failed',v,false,'player');}
    else if(name==='pause')ownerReport(owner,'paused',v,true,'');
    else if(name==='playing'||name==='timeupdate'&&nowMs()-owner.last>=15000&&!v.paused)ownerReport(owner,'playing',v,true,'');
  }
  window.hcStopOwnerOnline=function(token){
    var owner=ownerOnline;if(!owner||owner.token!==token)return false;
    clearTimeout(owner.timer);clearTimeout(owner.heartbeat);
    if(owner.control){clearTimeout(owner.control.timer);owner.control=null;}
    ownerOnline=null;return true;
  };
  window.hcStartOwnerOnline=function(token,data){
    if(!/^[0-9a-f]{32}$/.test(token)||!data||data.isonline!==true||typeof data.url!=='string'||
       !window.Node01Diagnostics||!window.Lampa||!Lampa.Player)return false;
    if(ownerOnline)ownerReport(ownerOnline,'ended',null,false,'');
    var owner={token:token,trial:null,proven:false,last:0,timer:null,heartbeat:null,rateSeen:new Set(),rateWindow:null,rateDone:[],rateLevel:-1,rateEpoch:1,rateFrom:0,rateAverage:0,ratePeak:0,skipBuffer:false};ownerOnline=owner;
    owner.timer=setTimeout(function(){ownerReport(owner,'failed',null,false,'timeout');},42000);
    data.node01_owner_online=token;
    try{Lampa.Player.play(data);return true;}catch(e){ownerReport(owner,'failed',null,false,'player');return false;}
  };
  var actualTrial=null, actualSequence=0;
  function stopContent(trial){
    if(!trial)return;
    try{if(trial.callback!==null&&typeof trial.video.cancelVideoFrameCallback==='function')trial.video.cancelVideoFrameCallback(trial.callback);}catch(e){}
    if(trial.timer!==null)clearTimeout(trial.timer);
    trial.callback=null;trial.timer=null;
  }
  function finishContent(trial,outcome,frames){
    if(!trial||trial!==actualTrial)return;
    actualTrial=null;stopContent(trial);
    var width=outcome<=2?Math.round(trial.video.videoWidth||0):0,height=outcome<=2?Math.round(trial.video.videoHeight||0):0;
    try{if(window.Node01Diagnostics)window.Node01Diagnostics.contentResult(trial.sequence,outcome,trial.mask,frames||0,width,height,trial.failure,trial.http,Math.max(0,Math.min(35000,Math.round(nowMs()-trial.started))));}catch(e){}
    if(trial.owner&&ownerOnline===trial.owner){
      if(outcome<=2&&frames>=2){trial.owner.proven=true;clearTimeout(trial.owner.timer);ownerReport(trial.owner,'playing',trial.video,true,'');trial.owner.heartbeat=setTimeout(function(){ownerHeartbeat(trial.owner);},15000);}
      else ownerReport(trial.owner,'failed',null,false,outcome===4?'timeout':'player');
    }
  }
  function observeContentRoute(engine,src,format,data,video,explicitContent){
    if(actualTrial)finishContent(actualTrial,5,0);
    if(!explicitContent||!data||data.node01_diag_sequence||data.isonline!==true||!video||
       !window.Node01Diagnostics||typeof window.Node01Diagnostics.contentStart!=='function')return;
    var kind=engine===1&&format==='direct'?1:engine===2&&format==='hls'?2:0;
    if(!kind)return;
    var url;
    try{url=new URL(src,location.href);if(!/^https?:$/.test(url.protocol))return;}catch(e){return;}
    // Only explicit MP4/M4V and hls.js program; other containers/engines remain unknown.
    if(kind===1&&!/\.(mp4|m4v)$/i.test(url.pathname))return;
    var trial={sequence:++actualSequence,kind:kind,source:url.href,video:video,hls:null,loaded:false,mask:0,
      timer:null,callback:null,frameTime:null,frameCount:0,baseTime:null,baseFrames:null,failure:0,http:0,started:nowMs()};
    actualTrial=trial;
    if(ownerOnline&&data.node01_owner_online===ownerOnline.token){ownerOnline.trial=trial;trial.owner=ownerOnline;}
    try{if(window.Node01Diagnostics.contentStart(trial.sequence,engine,kind)!==true){actualTrial=null;return;}}catch(e){actualTrial=null;return;}
    trial.timer=setTimeout(function(){finishContent(trial,4,0);},32000);
  }
  function contentSource(trial,v){
    if(!trial||trial!==actualTrial||v!==trial.video)return false;
    try{
      if(v!==Lampa.PlayerVideo.video()||!document.contains(v))return false;
      if(trial.kind===1)return new URL(v.currentSrc,location.href).href===trial.source;
      return trial.hls!==null&&trial.hls.media===v&&/^blob:/.test(v.currentSrc||'');
    }catch(e){return false;}
  }
  function observeContentHls(hls,src,parser,events){
    var trial=actualTrial;
    if(!trial||trial.kind!==2||parser||trial.hls!==null)return;
    try{if(new URL(src,location.href).href!==trial.source)return;}catch(e){return;}
    trial.hls=hls;
    [[events.MANIFEST_LOADED,1],[events.LEVEL_LOADED,2],[events.FRAG_LOADED,4]].forEach(function(item){
      if(item[0])hls.on(item[0],function(_,data){
        if(trial!==actualTrial||trial.hls!==hls)return;
        if(item[1]===4&&!completeMainFragment(data))return;
        trial.mask|=item[1];
      });
    });
    if(events.LEVEL_SWITCHED&&trial.owner)hls.on(events.LEVEL_SWITCHED,function(_,data){
      if(ownerOnline===trial.owner&&trial.owner.trial===trial&&trial.hls===hls&&data)ownerRendition(trial.owner,hls,data.level);
    });
    if(events.FRAG_LOADED&&trial.owner)hls.on(events.FRAG_LOADED,function(_,data){
      if(ownerOnline===trial.owner&&trial.owner.trial===trial&&trial.hls===hls)ownerRate(trial.owner,data);
    });
    if(events.ERROR)hls.on(events.ERROR,function(_,data){
      if(trial!==actualTrial||!data||!data.fatal)return;
      trial.failure=hlsFailure(data);trial.http=hlsStatus(data);finishContent(trial,3,0);
    });
  }
  function contentFrameReady(trial,v){
    return trial.loaded&&contentSource(trial,v)&&!v.paused&&!v.seeking&&v.readyState>=2&&v.videoWidth>0&&v.videoHeight>0&&
      (trial.kind===1||(trial.mask&4)!==0);
  }
  function contentFrameCallback(trial,v){
    function frame(_,meta){
      trial.callback=null;
      if(trial!==actualTrial)return;
      if(contentFrameReady(trial,v)&&meta&&Number.isFinite(meta.mediaTime)&&Number.isFinite(meta.presentedFrames)){
        trial.mask|=8;
        if(trial.frameTime===null){trial.frameTime=meta.mediaTime;trial.frameCount=meta.presentedFrames;}
        else if(meta.mediaTime>trial.frameTime&&meta.presentedFrames>trial.frameCount){
          finishContent(trial,1,Math.min(10000,meta.presentedFrames-trial.frameCount+1));return;
        }
      }
      if(trial===actualTrial)try{trial.callback=v.requestVideoFrameCallback(frame);}catch(e){finishContent(trial,4,0);}
    }
    try{trial.callback=v.requestVideoFrameCallback(frame);}catch(e){finishContent(trial,4,0);}
  }
  function contentMediaEvent(name,v){
    var trial=actualTrial;
    if(!trial||v!==trial.video)return;
    if(name==='loadstart'){
      if(contentSource(trial,v)){trial.loaded=true;trial.mask|=8;}
      else if(trial.loaded)finishContent(trial,5,0);
      return;
    }
    if(!trial.loaded||!contentSource(trial,v))return;
    if(name==='error'){trial.failure=12;finishContent(trial,3,0);return;}
    if(name==='seeking'||name==='ended'){finishContent(trial,4,0);return;}
    if(!contentFrameReady(trial,v)||(name!=='playing'&&name!=='timeupdate'))return;
    if(trial.baseTime===null){
      trial.baseTime=v.currentTime;trial.baseFrames=decodedFrames(v);
      if(typeof v.requestVideoFrameCallback==='function')contentFrameCallback(trial,v);
    }
    if(typeof v.requestVideoFrameCallback!=='function'&&name==='timeupdate'&&trial.baseFrames!==null&&v.currentTime-trial.baseTime>=.2){
      var frames=decodedFrames(v);
      if(frames!==null&&frames-trial.baseFrames>=2)finishContent(trial,2,Math.min(10000,frames-trial.baseFrames));
    }
  }
  var actions=['main','movie','tv','search','favorite','history','settings','play','online','torrent','book','like','back'];
  document.addEventListener('click',function(e){
    var el=e.target&&e.target.closest?e.target.closest('[data-action],button,.selector'):null;
    if(!el)return;
    var a=el.getAttribute('data-action')||'',kind=actions.indexOf(a)+1;
    if(!kind&&el.matches('button,.selector'))kind=14;
    if(kind)trace(1,kind,el.tagName==='BUTTON'?1:0);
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
      diagnosticMediaEvent(name,v);
      contentMediaEvent(name,v);ownerMediaEvent(name,v);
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
  document.addEventListener('timeupdate',function(e){if(e.target&&e.target.tagName==='VIDEO'){diagnosticMediaEvent('timeupdate',e.target);contentMediaEvent('timeupdate',e.target);ownerMediaEvent('timeupdate',e.target);}},true);
  window.addEventListener('error',function(){trace(5,1);});
  window.addEventListener('unhandledrejection',function(){trace(5,2);});
  var c=window.hcProfile||{}, s=window.localStorage, errors=0;
  window.node01SearchMoreReady=!!(c.embedded&&c.parser&&c.searchContinuation);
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
  // Status is a numeric local snapshot, not credentials, URL, or proof that
  // every feature works. 0 waiting, 1 script loaded, 2 error reported, 3 timeout.
  var addonStatus=scripts.map(function(){return 0;}), addonUrls=new Map(), addonDeadline=0;
  window.hcAddonStatus=function(){return addonStatus.slice();};
  window.addEventListener('error',function(e){
    if(!addonUrls.has(e.filename))return;
    var i=addonUrls.get(e.filename);
    if(addonStatus[i]!==2){addonStatus[i]=2;errors++;}
    if(window.hcResult==='ok')window.hcResult='error';
  });
  function next(i){
    if(i===scripts.length){window.hcResult=errors?'error':'ok';return;}
    if(!addonDeadline) addonDeadline=Date.now()+24000;
    if(Date.now()>=addonDeadline){
      while(i<scripts.length){addonStatus[i++]=3;errors++;}
      window.hcResult='error';return;
    }
    var node=document.createElement('script'), finished=false, timer;
    function done(status){
      if(finished)return;
      finished=true;clearTimeout(timer);
      if(addonStatus[i]!==2){
        addonStatus[i]=status;
        if(status!==1)errors++;
      }
      node.onload=null;node.onerror=null;
      if(status===3){addonUrls.delete(node.src);node.remove();}
      next(i+1);
    }
    node.onload=function(){done(1);};
    node.onerror=function(){done(2);};
    node.src=scripts[i].managedOnline?'/hc-online/online.js':'/addon/'+i+'?v='+c.rev;
    addonUrls.set(node.src,i);
    timer=setTimeout(function(){done(3);},Math.max(1,Math.min(4000,addonDeadline-Date.now())));
    document.body.appendChild(node);
  }
  window.hcStartDiagnosticVideo=function(height,sequence,benchmark){
    if(!c.diagnosticMedia||[360,1080,2160].indexOf(height)<0||!Number.isInteger(sequence)||sequence<0)return;
    if(diagnosticTrial)diagnosticFinish(diagnosticTrial,5,0);
    if(benchmark===true&&(height!==360||sequence<=0||typeof performance==='undefined'||!window.Node01Diagnostics||
      typeof window.Node01Diagnostics.benchmarkVideoResult!=='function'))return;
    if(sequence>0)diagnosticTrial={sequence:sequence,height:height,started:Date.now(),armed:false,video:null,callback:null,frameTime:null,frames:0,
      benchmark:benchmark===true,benchmarkStart:benchmark===true?performance.now():null,firstMs:-1,proof:0,stalls:0,waitMs:0,waitSince:null};
    var q={360:location.origin+'/hc-diag/360.m3u8',1080:location.origin+'/hc-diag/1080.m3u8',2160:location.origin+'/hc-diag/2160.m3u8'};
    // Each native test chooses one format. Do not let the default user quality
    // override it. Ordinary legacy diagnostic can retain quality switching.
    var data={title:'NODE01 — тест без звука',url:q[height],quality:sequence>0?{[height]:q[height]}:q,
      launch_player:'lampa',hls_type:'hlsjs',node01_diag_sequence:sequence};
    try{Lampa.Player.play(data);}catch(e){if(diagnosticTrial)diagnosticFinish(diagnosticTrial,3,0);}
  };
  var diagnosticAdded=false;
  function addDiagnosticMenu(){
    if(diagnosticAdded||!Lampa.Menu||!Lampa.Menu.addButton)return;
    diagnosticAdded=true;
    if(c.diagnosticMedia)Lampa.Menu.addButton('<span>01</span>','NODE01 · Проверка видео',function(){
      Lampa.Menu.close();
      if(window.Node01Diagnostics&&typeof window.Node01Diagnostics.videoCheck==='function')window.Node01Diagnostics.videoCheck();
      else window.hcStartDiagnosticVideo(360,0); // old client: playback only, no proof
    });
    if(window.Node01Diagnostics&&typeof window.Node01Diagnostics.profileStatus==='function'){
      Lampa.Menu.addButton('<span>01</span>','NODE01 · Расширения и связь',function(){
        Lampa.Menu.close();
        window.Node01Diagnostics.profileStatus(JSON.stringify(addonStatus));
      });
    }
    if(window.Node01Diagnostics&&typeof window.Node01Diagnostics.syncLogs==='function'){
      Lampa.Menu.addButton('<span>01</span>','NODE01 · Передать журнал телефону',function(){
        Lampa.Menu.close();window.Node01Diagnostics.syncLogs();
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
          Lampa.Player.listener.follow(phase,function(){if(phase==='create'||phase==='destroy'||phase==='external')pendingQuality=0;
            if(diagnosticTrial&&(phase==='external'||phase==='destroy'&&diagnosticTrial.armed))diagnosticFinish(diagnosticTrial,5,0);
            trace(8,i+1,0,0);});
        });
      }catch(e){}
      next(0);
    }else if(attempts++<320)setTimeout(wait,100);
    else window.hcResult='error';
  }
  setTimeout(wait,100);
}());
