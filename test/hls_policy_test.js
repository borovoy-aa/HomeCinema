'use strict';
// No DOM/network/media: exercise actual bridge helpers against numeric fixtures,
// and check generated pinned Lampa uses the current hls.js API.
const fs=require('fs'),vm=require('vm'),assert=require('assert');
const bridge=fs.readFileSync('tv/src/main/assets/bridge.js','utf8');
const marker='  var actions=';
assert(bridge.indexOf(marker)>0);
const traces=[];
const Events={ERROR:'error',MANIFEST_LOADED:'manifest',LEVEL_LOADED:'level',FRAG_LOADED:'fragment'};
const context={URL, location:{href:'http://localhost/index.html',origin:'http://localhost'}, Hls:{Events}};
context.window=context;context.Node01Trace={event(...a){traces.push(a);}};
vm.createContext(context);vm.runInContext(bridge.split(marker)[0]+'})();',context);
const {hcMediaFormat,hcHlsErrorMessage,hcHlsObserve}=context;
assert.equal(hcMediaFormat('http://localhost/video.MP4?redirect=.m3u8'),'direct');
assert.equal(hcMediaFormat('http://localhost/video.m3u8?secret=1'),'hls');
assert.equal(hcMediaFormat('http://localhost/get?file=.m3u8'),'');
assert.equal(hcMediaFormat('http://localhost/video.mpd?x=.m3u8'),'dash');
function observer(parser=false){
  const events={};
  hcHlsObserve({on(event,fn){events[event]=fn;}},'https://example.invalid/stream.m3u8?secret=x',parser);
  return (event,data)=>events[event](event,data);
}
let emit=observer();
emit('manifest',{response:{code:200,url:'https://example.invalid/?token=nope'}});
emit('manifest',{response:{code:200,url:'https://example.invalid/?token=nope'}});
emit('fragment',{frag:{url:'https://example.invalid/segment.ts?token=nope'}});
emit('error',{details:'manifestLoadError',fatal:true,response:{code:403,url:'https://example.invalid/?token=nope'}});
emit('error',{details:'manifestLoadError',fatal:true,response:{code:403,url:'https://example.invalid/?token=nope'}});
emit('error',{details:'manifestLoadError',fatal:true,networkDetails:{status:0}});
emit('error',{details:'bufferStalledError',fatal:false});
assert.deepStrictEqual(traces,[[10,1,200,2],[10,3,0,2],[9,1,403,3],[9,1,0,3],[9,9,0,2]]);
emit=observer(true);
emit('error',{details:'manifestParsingError',fatal:true,response:{code:200,url:'http://localhost/file'}});
assert.deepStrictEqual(traces.at(-1),[9,3,200,5]);
assert(!JSON.stringify(traces).includes('token'));
assert(hcHlsErrorMessage({details:'manifestLoadError',response:{code:403,url:'secret'}}).includes('403'));
assert(!hcHlsErrorMessage({details:'manifestLoadError',response:{code:403,url:'secret'}}).includes('secret'));
assert(hcHlsErrorMessage({details:'manifestLoadError',networkDetails:{status:0}}).includes('CORS'));
const app=fs.readFileSync('tv/generated/assets/lampa/app.min.js','utf8');
const begin=app.indexOf('  function node01ManifestPolicy('),end=app.indexOf('  function createProgram(',begin);
assert(begin>0&&end>begin);
vm.runInContext(app.slice(begin,end),context);
const policy=(v)=>context.node01ManifestPolicy({hls_manifest_timeout:v}).default;
for(const [v,t] of [[undefined,20000],[0,20000],[500,1000],[100000,60000],[7500,7500],['bad',20000]]){
  const p=policy(v);
  assert.equal(p.maxTimeToFirstByteMs,t);assert.equal(p.maxLoadTimeMs,t);
  assert.equal(p.timeoutRetry.maxNumRetry,1);assert.equal(p.errorRetry.maxNumRetry,1);
}
for(const marker of ['function createProgram(','function createParser(']){
  const start=app.indexOf(marker),finish=app.indexOf('.loadSource(src);',start);
  const constructor=app.slice(start,finish);
  assert(constructor.includes('manifestLoadPolicy: node01ManifestPolicy(playdata)'));
  assert(!constructor.includes('xhrSetup:'));
  assert(constructor.includes('window.hcHlsObserve'));
}
assert.equal(hcMediaFormat('https://example.invalid/signed?opaque=abc','hls'),'hls');
assert.equal(hcMediaFormat('https://example.invalid/movie.mp4?opaque=abc','hls'),'direct');
assert.equal(hcMediaFormat('https://example.invalid/signed','bogus'),'');
context.hcPlaybackRoute(2,'https://example.invalid/signed?secret=x','hls',{isonline:true,node01_media_format:'hls',headers:{Origin:'secret'}});
assert.deepStrictEqual(traces.at(-1),[11,2,2,31]);
context.hcPlaybackRoute(1,'https://example.invalid/movie.mp4','direct',{isonline:true});
assert.deepStrictEqual(traces.at(-1),[11,1,1,11]);
assert(context.hcVideoError({code:4,message:'CORS policy; https://example.invalid/?token=secret'}).includes('код 4'));
assert.deepStrictEqual(traces.at(-1),[12,4,1,0]);
assert(!JSON.stringify(traces).includes('secret'));
assert(app.includes("window.hcMediaFormat(src, node01Data.node01_media_format)"));
assert(app.includes("window.hcMediaFormat(src, playdata.node01_media_format)"));
assert(app.includes("node01Route(2)"));
// Exercise the real generated HLS handler and observer together. Recoverable
// stalls continue to be journaled but are handled by the media waiting spinner;
// do not show them as a persistent playback error. Fatal/other errors remain.
class FakeHls {
  constructor(){this.handlers={};}
  on(name,callback){(this.handlers[name]||=[]).push(callback);}
  loadSource(){} attachMedia(){}
  emit(name,data){for(const callback of this.handlers[name]||[])callback(name,data);}
}
FakeHls.Events={...Events,MANIFEST_PARSED:'parsed',SUBTITLE_TRACKS_UPDATED:'subtitles',CUES_PARSED:'cues'};
FakeHls.ErrorDetails={MANIFEST_PARSING_ERROR:'manifestParsingError'};
context.Hls=FakeHls;context.console={log(){}};context._hls=null;
const programStart=app.indexOf('  function createProgram('),programEnd=app.indexOf('  function createParser(',programStart);
vm.runInContext(app.slice(programStart,programEnd),context);
const uiErrors=[];
context.createProgram('https://example.invalid/video.m3u8',{}, {}, {error:(...a)=>uiErrors.push(a)});
const recordedBefore=traces.length;
context._hls.emit('error',{details:'bufferStalledError',fatal:false});
assert.deepStrictEqual(uiErrors,[]);
assert.deepStrictEqual(traces.slice(recordedBefore),[[9,9,0,2]]);
context._hls.emit('error',{details:'bufferStalledError',fatal:true});
assert.equal(uiErrors.length,1);assert.equal(uiErrors[0][1],true);
context._hls.emit('error',{details:'fragLoadError',fatal:false,response:{code:503}});
assert.equal(uiErrors.length,2);assert.equal(uiErrors[1][1],false);
assert(uiErrors[1][0].includes('503'));
assert(app.includes("_video.addEventListener('ended', function () {\n      loader(false);\n      listener$9.send('ended', {});"));
// Exact pinned content callback restores the play data after preroll teardown
// and hands the same data to the real HLS dispatcher.
assert(app.includes("Preroll.show(data, function () {\n        work = data;\n        listener$7.send('start', data);"));
assert(app.includes("PlayerVideo.url(Torserver.toPlayUrl(data.url), false, data)"));
assert(app.includes("var node01Data = node01PlaybackData || Player.playdata() || {};"));
assert(app.includes("HlsStream.shouldUseProgram(_video, node01Data)"));
assert(app.includes("HlsStream.createProgram(src, _video, node01Data,"));

console.log('HLS player policy, URL path, sanitized messages, stage/status/fatal/origin flags and duplicate suppression passed');
