const assert=require('node:assert/strict'),fs=require('node:fs'),vm=require('node:vm');
const source=fs.readFileSync('tv/src/main/assets/search_more.js','utf8');
let requests=[],pending=[],timers=new Map(),seq=0,n=0,now=1000;
const w={node01SearchMoreReady:true,crypto:{getRandomValues(a){a.fill(++n);return a;}},AbortController,location:{origin:'http://localhost',href:'http://localhost/index.html'},
  setTimeout(fn){timers.set(++seq,fn);return seq;},clearTimeout(i){timers.delete(i);},
  fetch(path,options){
    requests.push({path,headers:options.headers});
    if(path==='/hc-search-clear')return Promise.resolve({ok:true,json:()=>Promise.resolve({})});
    return new Promise((resolve,reject)=>pending.push({resolve,reject}));
  }};
vm.runInNewContext(source,{window:w,URL,Date:{now:()=>now},Map,Array,Uint8Array});
const flush=()=>new Promise(resolve=>setImmediate(resolve));
const resolve=(i,rows,more)=>pending[i].resolve({ok:true,json:()=>Promise.resolve({rows,more})});
const token=c=>c.repeat(32);
const row=(c,seeds)=>({Title:'Test '+c,MagnetUri:'magnet:?xt=urn:btih:'+c.repeat(40),Seeders:seeds});
(async()=>{
  let session=w.Node01SearchMore.create(),out=[],calls=0;
  assert.equal(session.initial('https://outside.invalid/api/v1/search',x=>x,()=>{},()=>{}),false);
  assert(session.initial('/api/v1/search?query=one',x=>x,x=>out.push(x.Results),()=>assert.fail('search failed')));
  assert(session.initial('/api/v1/search?query=two',x=>x,x=>out.push(x.Results),()=>assert.fail('search failed')));
  assert.equal(requests[0].headers['X-Node01-Search-Group'],requests[1].headers['X-Node01-Search-Group']);
  resolve(0,[row('a',1)],token('a'));resolve(1,[row('a',2),row('b',2)],token('b'));await flush();
  session.seal(()=>{});assert(session.available());
  let current=w.Node01SearchMore.merge(out[0],out[1]);assert.equal(current.length,2);
  assert(session.next(current,x=>{current=x;calls++;}));
  assert.equal(session.next(current,()=>assert.fail('double click')),false);
  assert.equal(requests.at(-1).path,'/hc-search-more');
  assert.equal(requests.at(-1).headers['X-Node01-Search-Handle'],token('a'));
  resolve(2,[row('a',1),row('c',3)],'');await flush();
  assert.equal(current.length,3);assert.equal(current[0].Seeders,2);assert.equal(calls,1);assert(session.available());
  assert(session.next(current,x=>{current=x;calls++;}));
  pending[3].reject(Error('private URL'));await flush();
  assert.equal(current.length,3);assert.equal(calls,2);assert(!session.available());assert(!session.label().includes('private URL'));
  assert.equal(requests.filter(x=>x.path.startsWith('/api/v1/search')).length,2);
  session.close();assert.equal(requests.at(-1).path,'/hc-search-clear');
  session=w.Node01SearchMore.create();out=[];
  assert(session.initial('/api/v1/search?query=stale',x=>x,x=>out.push(x),()=>{}));
  session.close();resolve(4,[row('b',1)],token('c'));await flush();assert.equal(out.length,0);
  session=w.Node01SearchMore.create();
  assert(session.initial('/api/v1/search?query=expiry',x=>x,x=>out.push(x),()=>{}));
  resolve(5,[],token('d'));await flush();session.seal(()=>{});assert(session.available());
  now+=46000;assert(!session.available());session.close();
  w.node01SearchMoreReady=false;assert.equal(w.Node01SearchMore.create(),null);
  console.log('Search continuation client: two queries, explicit one-shot merge, duplicate, error, close, stale response, expiry, disabled legacy');
})().catch(err=>{console.error(err);process.exitCode=1;});
