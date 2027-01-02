'use strict';
// Incremental SHA-256, fixed 64-byte staging block + 64 words. Browser File is
// read in <=512 KiB slices; never convert the full file to an ArrayBuffer.
class QueueSha256 {
  constructor(){
    this.h=new Uint32Array([0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19]);
    this.w=new Uint32Array(64);this.tail=new Uint8Array(64);this.used=0;this.bytes=0;this.done=false;
  }
  static k=new Uint32Array([
    0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
    0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
    0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
    0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
    0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
    0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
    0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
    0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2]);
  block(buf,off){
    const w=this.w,h=this.h,k=QueueSha256.k,r=(x,n)=>(x>>>n)|(x<<(32-n));
    for(let i=0;i<16;i++){const j=off+i*4;w[i]=(buf[j]<<24)|(buf[j+1]<<16)|(buf[j+2]<<8)|buf[j+3];}
    for(let i=16;i<64;i++){const a=w[i-15],b=w[i-2];w[i]=(w[i-16]+(r(a,7)^r(a,18)^(a>>>3))+w[i-7]+(r(b,17)^r(b,19)^(b>>>10)))>>>0;}
    let [a,b,c,d,e,f,g,j]=h;
    for(let i=0;i<64;i++){
      const t1=(j+(r(e,6)^r(e,11)^r(e,25))+((e&f)^(~e&g))+k[i]+w[i])>>>0;
      const t2=((r(a,2)^r(a,13)^r(a,22))+((a&b)^(a&c)^(b&c)))>>>0;
      j=g;g=f;f=e;e=(d+t1)>>>0;d=c;c=b;b=a;a=(t1+t2)>>>0;
    }
    h[0]+=a;h[1]+=b;h[2]+=c;h[3]+=d;h[4]+=e;h[5]+=f;h[6]+=g;h[7]+=j;
  }
  update(buf){
    if(this.done||!(buf instanceof Uint8Array)||this.bytes+buf.length>8*1024**3)throw Error('digest');
    this.bytes+=buf.length;let i=0;
    if(this.used){let n=Math.min(64-this.used,buf.length);this.tail.set(buf.subarray(0,n),this.used);this.used+=n;i=n;
      if(this.used===64){this.block(this.tail,0);this.used=0;}}
    for(;i+64<=buf.length;i+=64)this.block(buf,i);
    if(i<buf.length){this.tail.set(buf.subarray(i),0);this.used=buf.length-i;}
  }
  finish(){
    if(this.done)throw Error('digest');this.done=true;const bits=this.bytes*8;
    this.tail[this.used++]=128;this.tail.fill(0,this.used);
    if(this.used>56){this.block(this.tail,0);this.tail.fill(0);}
    const view=new DataView(this.tail.buffer);view.setUint32(56,Math.floor(bits/4294967296));view.setUint32(60,bits>>>0);
    this.block(this.tail,0);return Array.from(this.h,v=>v.toString(16).padStart(8,'0')).join('');
  }
}
async function queueDigest(file,alive,progress){
  const hash=new QueueSha256();for(let off=0;off<file.size;off+=512*1024){
    if(!alive())throw Error('cancel');
    const data=new Uint8Array(await file.slice(off,Math.min(file.size,off+512*1024)).arrayBuffer());
    if(!alive()||data.length!==Math.min(512*1024,file.size-off))throw Error('cancel');
    hash.update(data);progress(Math.min(file.size,off+data.length));await new Promise(resolve=>setTimeout(resolve,0));
  }return hash.finish();
}
(function(){
  const card=$('queue-card');if(!card)return;
  const max=8*1024**3,types={png:'image/png',jpg:'image/jpeg',jpeg:'image/jpeg',pdf:'application/pdf',mp4:'video/mp4',mov:'video/quicktime',webm:'video/webm',mkv:'video/x-matroska'};
  let view=null,files=[],session='',busy=false,generation=0,xhr=null;
  const status=$('queue-result'),list=$('queue-items'),input=$('queue-files');
  const allowed=()=>admin&&!!csrf&&snapshotFresh;
  // A status transport failure is not revocation. In-flight work and explicit
  // cancellation use the existing authenticated session, never a new one.
  const active=()=>admin&&!!csrf&&session===csrf;
  function sync(on){
    card.hidden=!on;
    if(!on||session&&session!==csrf){generation++;if(xhr)xhr.abort();view=null;files=[];session='';busy=false;input.value='';list.textContent='';}
    paint();
  }
  function paint(){
    const enabled=allowed();const rows=Array.isArray(view?.items)?view.items:[];
    $('queue-request').disabled=!enabled||busy||rows.some(r=>!['done','cancelled'].includes(r.status));
    $('queue-refresh').disabled=!enabled||!active()||busy||!view;
    $('queue-start').disabled=!enabled||!active()||busy||!view?.approved||!rows.some(r=>['ready','failed'].includes(r.status));
    $('queue-cancel').disabled=!active()||!view||!rows.some(r=>!['done','cancelled'].includes(r.status));
    input.disabled=busy||rows.some(r=>!['done','cancelled'].includes(r.status));
    list.textContent='';
    const labels={pending:'Ожидает разрешения',ready:'Готов к отправке',receiving:'Приём',done:'Принят',failed:'Не принят',cancelled:'Отменён'};
    for(const row of rows){
      const item=document.createElement('p');item.textContent=row.name+' · '+(row.bytes/1048576).toFixed(1)+' МиБ · '+(labels[row.status]||'?');
      list.append(item);
      if(view.approved&&!busy&&!['done','cancelled'].includes(row.status)){
        const cancel=document.createElement('button');cancel.type='button';cancel.textContent='Отменить файл';cancel.onclick=()=>action(async()=>{view=await call('queue-cancel-item',{id:view.id,index:row.index});},true);list.append(cancel);
      }
    }
  }
  async function call(route,data,signal){
    const access=session;const controller=new AbortController();const timer=setTimeout(()=>controller.abort(),8000);
    let response;try{response=await fetch(api+route,{method:'POST',headers:{'Content-Type':'application/json','X-Node01-CSRF':access},body:JSON.stringify(data),signal:controller.signal,redirect:'error'});}finally{clearTimeout(timer);}
    if(!active()||session!==access)throw Error('Доступ изменился');
    if(!response.ok)throw Error(await response.text());return response.json();
  }
  async function action(fn,cancelOnly=false){
    if(busy||!(cancelOnly?active():allowed()))return;busy=true;paint();
    try{await fn();}catch(e){if(active())status.textContent=e.message||'Не удалось выполнить действие';}
    finally{busy=false;paint();}
  }
  function upload(file,grant,id,alive){
    return new Promise((resolve,reject)=>{
      if(!alive())return reject(Error('Передача отменена'));
      const req=new XMLHttpRequest();xhr=req;req.open('POST',api+'queue-upload');req.responseType='json';req.timeout=grant.timeoutMs+10000;
      req.setRequestHeader('Content-Type','application/octet-stream');req.setRequestHeader('X-Node01-CSRF',session);req.setRequestHeader('X-Node01-Queue-Id',id);req.setRequestHeader('X-Node01-Queue-Ticket',grant.ticket);
      req.upload.onprogress=e=>{if(alive())status.textContent=file.name+' · отправлено '+(e.loaded/1048576).toFixed(1)+' МиБ';};
      req.onload=()=>{xhr=null;if(req.status===200&&req.response?.received===file.size)resolve();else reject(Error('Приём файла не подтверждён. Обновите очередь.'));};
      req.onerror=req.ontimeout=req.onabort=()=>{xhr=null;reject(Error('Приём прерван. Проверьте очередь на телефоне.'));};
      req.send(file);
    });
  }
  $('queue-request').onclick=()=>action(async()=>{
    files=Array.from(input.files||[]);session=csrf;
    const items=files.map(f=>({name:f.name,mime:types[f.name.split('.').pop().toLowerCase()]||'',bytes:f.size}));
    if(!items.length||items.length>10||items.some(i=>!i.mime||i.bytes<16)||items.reduce((v,i)=>v+i.bytes,0)>max)throw Error('Выберите до 10 поддерживаемых файлов, суммарно не более 8 ГиБ.');
    view=await call('queue-request',{items});status.textContent='На телефоне откройте Файлы → Очередь файлов и подтвердите список. Затем нажмите «Проверить разрешение».';
  });
  $('queue-refresh').onclick=()=>action(async()=>{
    view=await call('queue-status',{id:view.id});status.textContent=view.approved?'Разрешение получено. Можно начать передачу.':'Ожидаем разрешение на телефоне.';
  });
  $('queue-start').onclick=()=>action(async()=>{
    const token=++generation,id=view.id,alive=()=>generation===token&&active()&&!document.hidden;
    for(const row of view.items){
      if(!alive())throw Error('Передача остановлена');
      if(['done','cancelled'].includes(row.status))continue;
      if(row.status==='failed')view=await call('queue-retry',{id,index:row.index});
      else if(row.status!=='ready')throw Error('Проверьте состояние очереди');
      const file=files[row.index];
      if(!file||file.name!==row.name||file.size!==row.bytes)throw Error('Исходный файл недоступен');
      const sha256=await queueDigest(file,alive,n=>{status.textContent='Проверка целостности: '+file.name+' · '+Math.round(100*n/file.size)+'%';});
      if(!alive())throw Error('Передача остановлена');
      const grant=await call('queue-prepare',{id,index:row.index,name:row.name,mime:row.mime,bytes:row.bytes,sha256});
      if(typeof grant.ticket!=='string'||!Number.isFinite(grant.timeoutMs)||grant.timeoutMs<1||grant.timeoutMs>7200000)throw Error('Разрешение недействительно');
      await upload(file,grant,id,alive);
      view=await call('queue-status',{id});paint();
    }
    status.textContent='Очередь завершена. Принятые файлы доступны на телефоне.';
  });
  $('queue-cancel').onclick=async()=>{
    if(!active()||!view)return;
    generation++;if(xhr)xhr.abort();
    try{view=await call('queue-cancel',{id:view.id});status.textContent='Очередь отменена. Принятые файлы сохранены.';}
    catch(e){status.textContent='Отмена не подтверждена. Проверьте телефон.';}finally{paint();}
  };
  document.addEventListener('visibilitychange',()=>{if(document.hidden&&busy){generation++;if(xhr)xhr.abort();}});
  window.nodeQueue={sync};sync(allowed());
})();
