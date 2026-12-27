'use strict';
// Production bridge, synthetic video callbacks only; no external media or I/O.
const fs=require('fs'),vm=require('vm'),assert=require('assert');
const listeners={},starts=[],results=[];let video,frame,clock=0,enabled=true;const timers=new Map();let nextTimer=0;
const context={URL,Date,performance:{now(){return ++clock;}},location:{href:'http://localhost/index.html',origin:'http://localhost'},
  document:{contains(v){return v===video;},addEventListener(name,fn){listeners[name]=fn;}},addEventListener(){},setTimeout(fn,ms){let id=++nextTimer;timers.set(id,{fn,ms});return id;},clearTimeout(id){timers.delete(id);},
  localStorage:{getItem(){return 'ru';},setItem(){}},hcProfile:{},Lampa:{PlayerVideo:{video(){return video;}}},
  Node01Diagnostics:{contentStart(...v){starts.push(v);return enabled;},contentResult(...v){results.push(v);}},
  Hls:{Events:{ERROR:'error',MANIFEST_LOADED:'manifest',LEVEL_LOADED:'level',LEVEL_SWITCHED:'switched',FRAG_LOADED:'frag'}}};
context.window=context;vm.createContext(context);vm.runInContext(fs.readFileSync('tv/src/main/assets/bridge.js','utf8'),context);
const direct='https://example.invalid/video.mp4?private=secret',hls='https://example.invalid/video.m3u8?secret=x';
function make(src){video={tagName:'VIDEO',currentSrc:src,videoWidth:1920,videoHeight:1080,readyState:2,paused:false,seeking:false,currentTime:0,
  requestVideoFrameCallback(cb){frame=cb;return 1;},cancelVideoFrameCallback(){}};return video;}
function send(name,target=video){listeners[name]({target});}
function firstFrames(){frame(0,{mediaTime:0,presentedFrames:1});frame(1,{mediaTime:0,presentedFrames:2});frame(2,{mediaTime:.1,presentedFrames:3});}
function route(engine,src,format,data={isonline:true},explicit=true){context.hcPlaybackRoute(engine,src,format,data,video,explicit);}
// preroll/diagnostic/unknown/external or no capability must not create evidence
make(direct);route(1,direct,'direct',{isonline:true},false);route(1,direct,'direct',{isonline:true,node01_diag_sequence:2});route(3,hls,'hls');assert.equal(starts.length,0);
enabled=false;route(1,direct,'direct');send('loadstart');send('playing');assert.equal(results.length,0);enabled=true;
make(direct);route(1,direct,'direct');const directSeq=starts.at(-1)[0];send('playing');assert.equal(results.length,0); // loadstart required
send('loadstart');send('playing');frame(0,{mediaTime:0,presentedFrames:1});assert.equal(results.length,0);
frame(1,{mediaTime:0,presentedFrames:2});assert.equal(results.length,0);frame(2,{mediaTime:.1,presentedFrames:3});
assert.deepEqual(results.at(-1).slice(0,8),[directSeq,1,8,3,1920,1080,0,0]);
// Same element now points to different media: no proof for the requested route.
make('https://example.invalid/ad.mp4');route(1,direct,'direct');send('loadstart');send('playing');assert.equal(results.length,1);
route(1,direct,'direct');assert.equal(results.at(-1)[1],5);
// Exact HLS instance, old event and missing fragment cannot certify a frame.
make('blob:http://localhost/one');route(2,hls,'hls');const seq=starts.at(-1)[0];const events={};
const engine={media:video,on(name,fn){(events[name]??=[]).push(fn);}};context.hcHlsObserve(engine,hls,false);send('loadstart');
for(const fn of events.manifest)fn(0,{});for(const fn of events.level)fn(0,{});send('playing');const before=results.length;
for(const fn of events.error)fn(0,{fatal:false,details:'fragLoadError',response:{code:503}});assert.equal(results.length,before);
function segment(frag={},data={}){
  return {frag:{type:'main',sn:0,level:0,stats:{loaded:8,total:8},...frag},payload:new ArrayBuffer(8),...data};
}
const invalid=[{},segment({type:'audio'}),segment({type:'subtitle'}),segment({sn:'initSegment'}),
  segment({bitrateTest:true}),segment({},{part:{}}),segment({stats:{loaded:8,total:8,aborted:true}}),
  segment({stats:{loaded:8,total:12}}),segment({},{payload:new ArrayBuffer(0)})];
for(const event of invalid)for(const fn of events.frag)fn(0,event);
send('timeupdate');firstFrames();assert.equal(results.length,before,'non-program or incomplete data must not certify HLS playback');
for(const fn of events.frag)fn(0,segment());send('timeupdate');firstFrames();assert.deepEqual(results.at(-1).slice(0,8),[seq,1,15,3,1920,1080,0,0]);
// Decoded fallback remains separate.
make(direct);delete video.requestVideoFrameCallback;let decoded=9;video.getVideoPlaybackQuality=()=>({totalVideoFrames:decoded,droppedVideoFrames:1});
route(1,direct,'direct');send('loadstart');send('playing');video.currentTime=.3;send('timeupdate');decoded+=2;send('timeupdate');assert.equal(results.at(-1)[1],2);
// Stale callbacks from an old route, fatal segment failure, and no secret in bridge messages.
make(direct);route(1,direct,'direct');send('loadstart');send('playing');const old=frame;
make('blob:http://localhost/two');route(2,hls,'hls');const failing={};context.hcHlsObserve({media:video,on(name,fn){(failing[name]??=[]).push(fn);}},hls,false);
const prior=results.length;old(0,{mediaTime:2,presentedFrames:40});assert.equal(results.length,prior);
for(const fn of events.frag)fn(0,segment()); // previous HLS instance
for(const event of invalid)for(const fn of failing.frag)fn(0,event);
for(const fn of failing.error)fn(0,{fatal:true,details:'fragLoadError',response:{code:503}});
assert.equal(results.at(-1)[2]&4,0);assert.equal(results.at(-1)[1],3);assert.equal(results.at(-1)[6],6);assert.equal(results.at(-1)[7],503);
assert(!JSON.stringify({results,starts}).includes('secret'));console.log('Content bridge: explicit post-preroll MP4/HLS, route/element, two frames, recovered 503, fatal segment, decoded fallback, no secrets OK');
// Remote owner command: a preroll or wrong token cannot certify the program.
const ownerReports=[];let ownerData;
context.Node01Diagnostics.ownerOnlineResult=(...args)=>ownerReports.push(args);
context.Lampa.Player={play(data){ownerData=data;}};
const ownerToken='a'.repeat(32);
assert.equal(context.hcStartOwnerOnline(ownerToken,{isonline:true,url:direct,vast:{url:'https://ad.invalid/clip'}}),true);
assert.equal(ownerData.vast.url,'https://ad.invalid/clip');
make('https://example.invalid/ad.mp4');route(1,video.currentSrc,'direct',ownerData,false);send('playing');
assert.equal(ownerReports.length,0);
make(direct);route(1,direct,'direct',{isonline:true,node01_owner_online:'b'.repeat(32)});send('loadstart');send('playing');firstFrames();
assert.equal(ownerReports.length,0);
make(direct);route(1,direct,'direct',ownerData,true);send('loadstart');send('playing');firstFrames();
assert.equal(ownerReports.length,1);
assert.deepEqual(ownerReports[0].slice(0,2),[ownerToken,'playing']);
assert.equal(ownerReports[0][4],1080);
const controls=[];context.Node01Diagnostics.ownerOnlineControlResult=(...args)=>controls.push(args);
video.duration=120;video.pause=function(){this.paused=true;};video.play=function(){this.paused=false;return Promise.resolve();};
assert.equal(context.hcOwnerOnlineControl('b'.repeat(32),'1'.repeat(32),'pause',0),false);
assert.equal(context.hcOwnerOnlineControl(ownerToken,'1'.repeat(32),'pause',0),true);
assert.equal(ownerReports.at(-1)[1],'paused');assert.deepEqual(controls.at(-1),[ownerToken,'1'.repeat(32),1]);
// Simulated scheduler: paused owner sends a fresh report every 15s,
// including beyond the server's 10-minute idle limit, without autoplay.
for(let i=0;i<80;i++){
  const heartbeat=[...timers].find(([,t])=>t.ms===15000);assert(heartbeat);
  timers.delete(heartbeat[0]);clock+=15000;heartbeat[1].fn();
  assert.equal(ownerReports.at(-1)[1],'paused');assert.equal(video.paused,true);
  if([35,43,79].includes(i))assert.equal(ownerReports.at(-1)[0],ownerToken);
}

assert.equal(context.hcOwnerOnlineControl(ownerToken,'2'.repeat(32),'play',0),true);
assert.equal(controls.length,1);send('playing');assert.equal(controls.at(-1)[1],'2'.repeat(32));
assert.equal(context.hcOwnerOnlineControl(ownerToken,'3'.repeat(32),'seek',20000),true);
assert.equal(controls.length,2);send('seeked');assert.equal(controls.at(-1)[1],'3'.repeat(32));
assert.equal(ownerReports.at(-1)[2],20000);
send('ended');assert.equal(ownerReports.at(-1)[1],'ended');assert(![...timers.values()].some(t=>t.ms===15000));
assert(!JSON.stringify(ownerReports).includes('secret'));console.log('Owner online bridge: ad not counted, wrong token refused, exact decoded frames, pause/end, private URL omitted PASS');
// Actual source->TV sampling accepts only complete main HLS program fragments.
const rateToken='c'.repeat(32);
assert.equal(context.hcStartOwnerOnline(rateToken,{isonline:true,url:hls}),true);
make('blob:http://localhost/owner');
route(2,hls,'hls',ownerData,true);
const rateEvents={},rateEngine={media:video,levels:[{attrs:{'AVERAGE-BANDWIDTH':'4000000',BANDWIDTH:'10000000'}},{attrs:{'AVERAGE-BANDWIDTH':'2000000',BANDWIDTH:'3000000'}}],on(name,fn){(rateEvents[name]??=[]).push(fn);}};
context.hcHlsObserve(rateEngine,hls,false);clock=0;for(const fn of rateEvents.switched)fn(0,{level:0});
for(const fn of rateEvents.manifest)fn(0,{});for(const fn of rateEvents.level)fn(0,{});
clock=10000;
function sample(sn,start,end,bytes,type='main',part=null,detached=false){
  let payload={byteLength:bytes};
  if(detached){payload=new ArrayBuffer(bytes);structuredClone(payload,{transfer:[payload]});assert.equal(payload.byteLength,0);}
  for(const fn of rateEvents.frag)fn(0,{frag:{sn,level:0,type,stats:{loaded:bytes,total:sn===4?0:bytes,loading:{start,end}}},part,payload});
}
sample(1,1000,2500,1500000);sample(1,2500,4000,1500000); // duplicate
sample(2,4000,5500,2000000,'audio'); // not program video
for(const fn of rateEvents.frag)fn(0,{frag:{sn:9,level:0,type:'main',stats:{loaded:123,total:123,loading:{start:4500,end:6000}}},part:null,payload:{byteLength:122}}); // incomplete payload
sample(3,3000,4500,2100000,'main',null,true);sample(4,5000,6500,1800000);
for(const fn of rateEvents.frag)fn(0,{frag:{sn:99,level:0,type:'main',stats:{loaded:123,total:123,loading:{start:6500,end:8000}}},part:null,payload:new ArrayBuffer(0)}); // empty, not detached
send('loadstart');send('playing');firstFrames();
const rateReport=ownerReports.at(-1);assert.equal(rateReport[0],rateToken);
assert.equal(rateReport[1],'playing');
assert.equal(rateReport[7].split(';')[0],'v2:2:4000000:10000000:-1');
const windows=rateReport[7].split(';')[1].split(',');assert.equal(windows.length,3);
assert.deepEqual(windows.map(x=>Number(x.split(':')[0])),[1500000,2100000,1800000]);
console.log('Owner source rate: 3 complete nonoverlapping main fragments, duplicate/audio excluded PASS');

for(const fn of rateEvents.switched)fn(0,{level:1});
assert.equal(ownerReports.at(-1)[7],'v2:3:2000000:3000000:-1;');
sample(10,1000,2500,1500000); // delayed old level cannot contribute
send('seeking');
assert.equal(ownerReports.at(-1)[7],'v2:4:2000000:3000000:-1;');
console.log('HLS declared average/peak, switch and seek discard stale windows PASS');
// Only the contiguous range containing currentTime is observed; no sum of
// disconnected ranges or fabricated estimate from file size/bitrate.
video.currentTime=10;video.duration=100;video.seeking=false;
video.buffered={length:3,start(i){return [0,8,40][i];},end(i){return [4,22.5,80][i];}};
send('playing');
assert.equal(ownerReports.at(-1)[7],'v2:4:2000000:3000000:12500;');
video.currentTime=30;send('playing');
assert.equal(ownerReports.at(-1)[7],'v2:4:2000000:3000000:0;');
video.seeking=true;send('seeking');
assert.equal(ownerReports.at(-1)[7],'v2:5:2000000:3000000:-1;');
send('playing');assert.equal(ownerReports.at(-1)[7],'v2:5:2000000:3000000:-1;');
video.seeking=false;video.currentTime=42;send('playing');
assert.equal(ownerReports.at(-1)[7],'v2:5:2000000:3000000:38000;');
video.buffered={length:1,start(){throw Error('unavailable');},end(){return 1;}};
send('playing');assert.equal(ownerReports.at(-1)[7],'v2:5:2000000:3000000:-1;');
console.log('Observed forward buffer: disjoint ranges, seek, zero and unavailable PASS');
