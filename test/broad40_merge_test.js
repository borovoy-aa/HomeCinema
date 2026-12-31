const fs=require('node:fs'),vm=require('node:vm'),assert=require('node:assert/strict');
const win={};vm.runInNewContext(fs.readFileSync('tv/src/main/assets/search_more.js','utf8'),{window:win,URL});
const base='magnet:?xt=urn:btih:'+'1'.repeat(40),t1=base+'&tr=udp%3A%2F%2Ffixture.invalid%3A1',t2=base+'&tr=https%3A%2F%2Ffixture.invalid%2Fother';
const row=(url,seeds=1,id=4)=>({Title:'Closed local fixture',MagnetUri:url,Seeders:seeds,Node01IndexerId:id});
const merge=(a,b)=>Array.from(win.Node01SearchMore.merge(a,b));
for(const [a,b] of [[row(t1),row(base,33)],[row(base,33),row(t1)],[row(t1),row(t1,33)]]){
 const out=merge([a],[b]);assert.equal(out.length,1);assert.equal(out[0].Seeders,33);assert.equal(out[0].MagnetUri,t1);
}
for(const [a,b] of [[row(t1),row(t2,33)],[row(t1),row(base,33,5)],[row(t1+'&xs=https%3A%2F%2Fa.invalid'),row(base,33)]]){
 const out=merge([a],[b]);assert.equal(out.length,2);assert.equal(out[0].MagnetUri,a.MagnetUri);assert.equal(out[1].MagnetUri,b.MagnetUri);
}
assert.equal(merge([row(t1)],[row(base),row(t2)]).length,3); // ambiguous bare row is independent
// The installed starter module must also share this behavior while merging two names.
const script=fs.readFileSync('lib/starter_pack.dart','utf8').split("const smartSearchScript = r'''")[1].split("'''")[0];
let pending=[],selected;
win.Lampa={Storage:{get:()=> 'prowlarr'},Parser:{get:(q,cb)=>pending.push(cb),clear(){}}};
vm.runInNewContext(script,{window:win,setTimeout,clearTimeout});
win.Lampa.Parser.get({movie:{title:'Example',original_title:'Alternative'},search:'Example'},r=>selected=r);
pending[0]({Results:[row(t1)]});pending[1]({Results:[row(base,33),row(t2,9,5)]});
assert.equal(selected.Results.length,2);assert.equal(selected.Results[0].Seeders,33);assert.equal(selected.Results[0].MagnetUri,t1);
console.log('Source-scoped non-degrading links: reverse arrival, tracker sets, private fields, ambiguous bare, smart search.');
// Timeout races are ordered by the lease deadline, not by promise/microtask delivery.
(async()=>{
 let now=0,timerId=0,pending=new Map(),reply,expired=0,done=0,unchanged;
 const w={node01SearchMoreReady:true,crypto:{getRandomValues:b=>b.fill(3)},AbortController,location:{origin:'http://localhost',href:'http://localhost/'},
   setTimeout(f,ms){pending.set(++timerId,{f,ms});return timerId},clearTimeout(i){pending.delete(i)},
   fetch(path){return new Promise(ok=>{reply=ok;});}};
 vm.runInNewContext(fs.readFileSync('tv/src/main/assets/search_more.js','utf8'),{window:w,Date:{now:()=>now},URL,Uint8Array});
 let q=w.Node01SearchMore.create(),rows;
 assert(q.initial('/api/v1/search',x=>x,x=>rows=x.Results,assert.fail));
 reply({ok:true,json:async()=>({rows:[row(t1)],more:'e'.repeat(32)})});await new Promise(setImmediate);
 q.seal(()=>{expired++;});now=44000;assert(q.next(rows,r=>{done++;unchanged=r===rows;}));
 now=45001;for(const {f,ms} of pending.values())if(ms===45000)f();
 assert.equal(expired,1);assert.match(q.label(),/истёк/);
 reply({ok:false});await new Promise(setImmediate);
 assert.equal(done,1);assert.equal(unchanged,true);assert.match(q.label(),/истёк/);
 console.log('A late HTTP refusal cannot overwrite the elapsed lease or initiate another search.');
})().catch(err=>{console.error(err);process.exitCode=1;});
