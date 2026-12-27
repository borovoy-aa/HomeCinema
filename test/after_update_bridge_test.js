'use strict';
// Direct production JS event path; no HTTP, synthetic fixed media events.
const fs=require('fs'),vm=require('vm'),assert=require('assert');
let video,frame,data,clock=0;
const listeners={},reports=[],quick=[];
const c={URL,Date,performance:{now:()=>clock},location:{href:'http://localhost/index.html',origin:'http://localhost'},
  document:{contains:v=>v===video,addEventListener:(name,fn)=>listeners[name]=fn},addEventListener(){},setTimeout(){return 1;},clearTimeout(){},
  localStorage:{getItem(){return 'ru';},setItem(){}},hcProfile:{diagnosticMedia:true},
  Lampa:{PlayerVideo:{video:()=>video},Player:{play:x=>data=x}},
  Node01Diagnostics:{videoResult:(...a)=>quick.push(a),benchmarkVideoResult:(...a)=>reports.push(a)}};
c.window=c;vm.createContext(c);vm.runInContext(fs.readFileSync('tv/src/main/assets/bridge.js','utf8'),c);
function event(name){listeners[name]({target:video});}
function begin(sequence,benchmark=true,fallback=false){
  clock=0;
  video={tagName:'VIDEO',videoWidth:640,videoHeight:360,readyState:2,paused:false,seeking:false,
    currentTime:0,duration:6,playbackRate:1,ended:false,
    requestVideoFrameCallback(cb){frame=cb;return 1;},cancelVideoFrameCallback(){}};
  if(fallback)delete video.requestVideoFrameCallback;
  c.hcStartDiagnosticVideo(360,sequence,benchmark);
  c.hcPlaybackRoute(2,data.url,'hls',data,video,false);
  event('playing');
}
function twoFrames(){clock=250;frame(0,{mediaTime:0.1,presentedFrames:1});clock=350;frame(1,{mediaTime:0.2,presentedFrames:2});}
function end(){clock=6800;video.currentTime=6;video.paused=true;video.ended=true;event('pause');event('ended');}
begin(1);twoFrames();assert.equal(reports.length,0);assert.equal(quick.length,0);
clock=1000;video.currentTime=0.8;event('waiting');clock=1010;event('waiting');clock=1400;event('playing');
end();assert.deepEqual(reports,[[1,2,250,1,400]]);
begin(2);twoFrames();video.paused=true;event('pause');end();assert.equal(reports.length,1);assert.deepEqual(quick.at(-1),[2,4,0]);
begin(3);twoFrames();video.currentTime=2;event('seeking');end();assert.equal(reports.length,1);
begin(4);twoFrames();video.playbackRate=2;event('timeupdate');end();assert.equal(reports.length,1);
begin(5,true,true);assert.deepEqual(quick.at(-1),[5,4,0]);assert.equal(reports.length,1);
begin(6,false);twoFrames();assert.deepEqual(quick.at(-1),[6,1,2]);assert.equal(reports.length,1);
begin(7);twoFrames();end();assert.deepEqual(reports.at(-1),[7,2,250,0,0]);
console.log('After update: actual JS callbacks, full end, one stall, pause/seek/rate/fallback rejection, old quick proof and zero stalls PASS');
