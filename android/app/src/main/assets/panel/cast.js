'use strict';
// Only active while both browsers explicitly join a local, temporary session.
// No upload of whole file; File slices are read on demand.
(()=>{
 const el=id=>document.getElementById(id), root=el('cast-card'), result=el('cast-result'), video=el('cast-video');
 let role='',file=null,session='',controller=null,pollTimer=null,serial=0,busy=false,failures=0;
 const supported=typeof File!=='undefined'&&typeof Blob.prototype.slice==='function'&&typeof Blob.prototype.arrayBuffer==='function';
 const say=t=>{result.textContent=t;};
 function canStart(){return snapshotFresh&&admin&&!!csrf&&!role&&!busy;}
 function paintStart(){
   el('cast-create').disabled=!canStart();el('cast-join').disabled=!canStart()||!supported;
 }
 function reset(message){
   serial++;clearTimeout(pollTimer);pollTimer=null;if(controller)controller.abort();controller=null;
   role='';file=null;session='';busy=false;failures=0;video.pause();video.removeAttribute('src');video.load();video.hidden=true;
   el('cast-code-output').hidden=true;el('cast-code-output').textContent='';
   el('cast-code').value='';el('cast-file').value='';el('cast-stop').hidden=true;
   el('cast-create').hidden=false;el('cast-join-form').hidden=false;paintStart();
   if(message)say(message);
 }
 async function call(path,data,token,signal,headers={}){
   const payload=data instanceof ArrayBuffer?data:JSON.stringify(data);
   const response=await fetch('/panel/api/cast-'+path,{method:'POST',credentials:'same-origin',cache:'no-store',redirect:'error',headers:{'content-type':data instanceof ArrayBuffer?'application/octet-stream':'application/json','x-node01-csrf':token,...headers},body:payload,signal});
   if(path==='chunk'&&response.status===409)return {stale:true};
   if(!response.ok)throw new Error('session unavailable');return response.json();
 }
 async function request(path,data,token,headers){
   const abort=new AbortController();controller=abort;
   const timer=setTimeout(()=>abort.abort(),6500);
   try{return await call(path,data,token,abort.signal,headers);}
   finally{clearTimeout(timer);if(controller===abort)controller=null;}
 }
 function stop(message='Трансляция остановлена.'){
   const token=session;reset(message);
   if(token)call('stop',{},token,undefined).catch(()=>{});
 }
 function setup(kind,token){
   role=kind;session=token;el('cast-stop').hidden=false;el('cast-create').disabled=true;el('cast-create').hidden=true;el('cast-join-form').hidden=true;el('cast-join').disabled=true;
   pollTimer=setTimeout(()=>poll(serial),0);
 }
 async function poll(generation){
   if(generation!==serial||!role)return;
   try{
     const token=session,status=await request('status',{},token);
     if(generation!==serial)return;
     if(status.state==='idle'||status.state==='busy'||status.role!==role){stop('Сеанс завершён. Начните новый.');return;}
     if(role==='receiver'&&status.state==='ready'&&video.hidden){
       el('cast-code-output').hidden=true;video.hidden=false;video.src='/panel/api/cast-video';
       say(video.canPlayType(status.type||'')?'Видео подключено до 3 часов. Нажмите ▶, чтобы начать просмотр со звуком.':'Формат может не поддерживаться браузером. Попробуйте ▶; при ошибке выберите MP4 H.264/AAC.');
     }else if(role==='sender'){
       if(!file)throw Error('no file');
       if(Number.isSafeInteger(status.id)){
         const offset=status.offset,length=status.length;
         if(!Number.isSafeInteger(offset)||!Number.isInteger(length)||offset<0||length<1||length>524288||offset+length>file.size)throw Error('invalid range');
         const bytes=await file.slice(offset,offset+length).arrayBuffer();
         if(generation!==serial)return;
         const ack=await request('chunk',bytes,token,{'x-node01-cast-id':String(status.id)});
         if(generation!==serial)return;
         // Seeking may supersede an in-flight range; it is not a transport failure.
         if(ack.stale===true){failures=0;pollTimer=setTimeout(()=>poll(generation),0);return;}
         if(ack.ok!==true)throw Error('unconfirmed fragment');
         say('Передаём нужные фрагменты. Оставьте Safari открытым.');
       }
     }
     failures=0;pollTimer=setTimeout(()=>poll(generation),role==='sender'?(Number.isSafeInteger(status.id)?25:250):1000);
   }catch(e){if(generation===serial){if(++failures>=3)stop('Связь потеряна или сеанс закончился. Начните трансляцию заново.');else{say('Связь прервалась. Повторяем запрос…');pollTimer=setTimeout(()=>poll(generation),300);}}}
 }
 el('cast-create').addEventListener('click',async()=>{
   if(!canStart())return;busy=true;paintStart();say('Создаём одноразовый код…');const token=csrf,generation=serial;
   try{
     const answer=await request('create',{},token);
     if(generation!==serial||!admin||token!==csrf)return;
     if(!/^\d{8}$/.test(answer.code))throw Error('bad code');
     setup('receiver',token);el('cast-code-output').textContent=answer.code;el('cast-code-output').hidden=false;
     say('Введите этот код на iPhone. Код действует 2 минуты.');
   }catch(e){if(generation===serial)say('Не удалось создать код. Проверьте связь с телефоном и попробуйте ещё раз.');}
   finally{if(generation===serial){busy=false;paintStart();}}
 });
 el('cast-join-form').addEventListener('submit',async e=>{
   e.preventDefault();if(!canStart()||!supported)return;
   const selected=el('cast-file').files[0],code=el('cast-code').value.trim();
   if(!selected||!/^\d{8}$/.test(code)||!Number.isSafeInteger(selected.size)||selected.size<1||selected.size>20*1024*1024*1024){say('Выберите видео до 20 ГиБ и введите код с ПК.');return;}
   const extension=(selected.name.split('.').pop()||'').toLowerCase();
   const type=({mp4:'video/mp4',m4v:'video/mp4',mov:'video/quicktime',webm:'video/webm'})[extension];
   if(!type){say('Выберите MP4, MOV или WebM.');return;}
   const token=csrf,generation=serial;busy=true;paintStart();say('Проверяем код и подключаем видео…');
   try{
     await request('join',{code,bytes:selected.size,type},token);
     if(generation!==serial||!admin||token!==csrf)return;
     file=selected;setup('sender',token);say('Подключено до 3 часов. Запустите видео на ПК. Оставьте Safari открытым.');
   }catch(e){if(generation===serial)say('Не удалось подключить видео. Проверьте код и связь с телефоном.');}
   finally{if(generation===serial){busy=false;paintStart();}}
 });
 el('cast-stop').addEventListener('click',()=>stop());
 const quality=()=>video.videoWidth&&video.videoHeight?'Воспроизведение: '+video.videoWidth+' × '+video.videoHeight+' · исходное качество, без перекодирования.':'Воспроизведение без перекодирования.';
 video.addEventListener('playing',()=>{if(role==='receiver')say(quality());});
 video.addEventListener('waiting',()=>{if(role==='receiver'&&!video.paused)say('Буферизация… Проверьте, открыт ли Safari на отправителе.');});
 video.addEventListener('error',()=>{if(role==='receiver')stop('Браузер не смог воспроизвести видео. Проверьте формат/кодек и связь. Попробуйте MP4 H.264/AAC.');});
 window.nodeCast={sync(allowed){
   root.hidden=!allowed;
   if(!allowed&&(role||busy))reset('Доступ отозван.');
   paintStart();
 }};
 window.addEventListener('pagehide',()=>{if(role||busy)stop();});
 // Explicitly stop when sender leaves foreground; no background camera or media access.
 document.addEventListener('visibilitychange',()=>{if(document.hidden&&role==='sender')stop('Safari был свёрнут. Начните новый сеанс.');});
})();