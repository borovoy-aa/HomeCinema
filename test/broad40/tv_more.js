const fs=require('fs'),vm=require('vm'),assert=require('assert/strict');
const src=fs.readFileSync('tv/src/main/assets/search_more.js','utf8');
const flush=()=>new Promise(r=>setImmediate(r));
const base='magnet:?xt=urn:btih:'+'a'.repeat(40);
const tr='&tr=https%3A%2F%2Ffixture.invalid%2Fa';
const row=(u,n)=>({Title:'Test',MagnetUri:u,Seeders:n});
async function check(mode){
 let ms=1000,seq=0,expiry=0,callbacks=0,resolve,waiters=new Map();
 let w={node01SearchMoreReady:true,crypto:{getRandomValues:b=>b.fill(3)},AbortController,location:{origin:'http://localhost',href:'http://localhost/index.html'},
  setTimeout(fn,t){waiters.set(++seq,{fn,t});return seq;},clearTimeout(i){waiters.delete(i);},
  fetch(path){if(path==='/hc-search-clear')return Promise.resolve({ok:true});return new Promise(r=>resolve=r);}};
 vm.runInNewContext(src,{window:w,Date:{now:()=>ms},URL,Uint8Array,Map,Array});
 let q=w.Node01SearchMore.create(),out=[];
 assert(q.initial('/api/v1/search?query=test',x=>x,x=>out=x.Results,()=>assert.fail()));
 resolve({ok:true,json:async()=>({rows:[row(base+tr,1)],more:'e'.repeat(32)})});await flush();
 q.seal(()=>expiry++);
 let expired=()=>{ms+=45001;for(let v of [...waiters.values()])if(v.t===45000)v.fn();};
 if(mode==='idle'){expired();assert(!q.available());console.log(mode,'expired',expiry);return;}
 const cb=r=>{out=r;callbacks++;};
 assert(q.next(out,cb));assert(!q.next(out,cb));
 if(mode==='close')q.close();
 if(mode==='late')expired();
 let added=mode==='bare'?row(base,4):row(base.replace('a'.repeat(40),'b'.repeat(40))+tr,4);
 resolve({ok:mode!=='fail',json:async()=>({rows:[added],more:mode==='pending'?'d'.repeat(32):''})});await flush();
 const before=q.label();if(!['late','close'].includes(mode))expired();
 console.log(mode,'rows='+out.length,'callbacks='+callbacks,'tracker='+out[0].MagnetUri.includes('&tr='),'before='+before,'after='+q.label(),'expiry='+expiry);
}
(async()=>{for(const t of ['idle','close','late','fail','complete','pending','bare'])await check(t);})().catch(e=>{console.error(e);process.exit(1)});
