#!/usr/bin/env python3
"""Compare immutable debug TV APKs on ONE disposable, isolated Android TV emulator.
Do not run against an owner device. Instrumentation overhead and observations are explicit."""
import argparse, contextlib, hashlib, http.server, importlib.util, io, json, os, re, ssl, subprocess, sys, tempfile, threading, time
from pathlib import Path
from PIL import Image
from matrix_rules import blocks, distribution, markers, parse_gfx, paired
ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('native',ROOT/'test/tv-native-playback-emulator.py')
n=importlib.util.module_from_spec(spec);spec.loader.exec_module(n)
ADB=n.adb
SHA=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()

def mono():return time.monotonic_ns()

def sha(s):
    if not re.fullmatch('[0-9a-f]{40}',s):raise ValueError('expected immutable Git SHA')
    return s

def dump(p,v):
    p.write_text(json.dumps(v,ensure_ascii=False,indent=2)+'\n')

def emit(p,v):
    with p.open('a') as f:f.write(json.dumps(v,ensure_ascii=False)+'\n')

class Lab(http.server.ThreadingHTTPServer):
    daemon_threads=True
    def __init__(self,ctx):
        self.ctx=ctx
        super().__init__(('127.0.0.1',18761),Timed)
    # Do TLS in each handler thread; do not serialize accept across concurrent handshakes.

class Timed(n.Handler):
    def setup(self):
        self.test_state=self.server.state
        lo=mono()
        self.request=self.server.ctx.wrap_socket(self.request,server_side=True)
        hi=mono()
        with self.test_state.lock:
            self.test_state.connseq=getattr(self.test_state,'connseq',0)+1
            self.cid=self.test_state.connseq
            self.test_state.events.append(dict(t='tls',connection=self.cid,start=lo,end=hi))
        super().setup()
    @property
    def state(self):return self.test_state
    def do_GET(self):
        lo=mono()
        with self.state.lock:self.state.events.append(dict(t='get',connection=self.cid,path=self.path,ns=lo))
        return super().do_GET()
    def end_headers(self):
        super().end_headers()
        if self.path=='/playback/media':
            with self.state.lock:self.state.events.append(dict(t='media-headers-written',connection=self.cid,ns=mono()))
    def respond(self,code,body,typ,extra=None,delay=0):
        ss=self.state;start=mono()
        if code==206 and getattr(ss,'throttle',0) and 2<=len(ss.ranges)<=4:
            delay=ss.throttle
        ret=super().respond(code,body,typ,extra,delay)
        with ss.lock:ss.events.append(dict(t='response',connection=self.cid,path=self.path,status=code,bytes=len(body),start=start,end=mono()))
        return ret

class TrialState(n.State):
    # primary matrix: start new playback at t=0; traced example includes a saved-position resume.
    def summary(self,status,first=False):
        r=super().summary(status,first);r['startPositionMs']=self.start_position;return r

class Reports(list):
    def __init__(self):super().__init__();self.ns=[]
    def append(self,r):self.ns.append(mono());super().append(r)

def generate(tmp):
    data={}
    for width,height in ((640,360),(1280,720),(1920,1080),(3840,2160)):
        p=tmp/f'{height}.mp4'
        # Constant identifiers remain visible while surrounding moving pixels exercise the decoder.
        inp=f'testsrc2=size={width}x{height}:rate=15'
        vf='drawbox=x=iw*.1:y=ih*.12:w=iw*.26:h=ih*.32:color=cyan:t=fill,drawbox=x=iw*.64:y=ih*.12:w=iw*.25:h=ih*.32:color=magenta:t=fill'
        subprocess.run(['ffmpeg','-nostdin','-v','error','-f','lavfi','-i',inp,'-vf',vf,'-t','24','-an','-c:v','libx264','-threads','2','-preset','ultrafast','-crf','32','-g','15','-pix_fmt','yuv420p','-movflags','+faststart',str(p)],check=True,timeout=240)
        data[height]=p.read_bytes()
    return data

def start_trace(d):
    cfg=ROOT/'test/latency/startup.pbtxt'
    remote='/data/misc/perfetto-traces/node01-matrix.pftrace'
    # --background-wait is essential: a sleeping collector is not a ready collector.
    res=subprocess.run(['adb','shell','perfetto','--txt','--background-wait','-c','-','-o',remote],input=cfg.read_bytes(),stdout=subprocess.PIPE,stderr=subprocess.STDOUT,timeout=20)
    (d/'perfetto-start.txt').write_bytes(res.stdout)
    if res.returncode:raise RuntimeError('Perfetto setup failed: '+res.stdout.decode(errors='replace')[:400])
    return remote

def clock_brackets():
    # /proc/uptime is quantized to 10 ms. Store intervals, not guessed exact cross-clock offsets.
    rows=[]
    for i in range(5):
        lo=mono(); value=shell('cat','/proc/uptime').split()[0];hi=mono()
        from decimal import Decimal
        device=int(Decimal(value)*1_000_000_000)
        rows.append({'hostSendNs':lo,'hostRecvNs':hi,'deviceBootLowNs':device,'deviceBootHighNs':device+10_000_000,
                     'hostMinusDeviceLo':lo-device-10_000_000,'hostMinusDeviceHi':hi-device})
    return rows

def pid():return subprocess.run(['adb','shell','pidof',n.APP],text=True,capture_output=True,timeout=10).stdout.strip()
def shell(*args):return ADB('shell',*args)
def verify_target():
    if ADB('devices').splitlines()[1:] != [ADB('get-serialno')+'\tdevice'] or not ADB('get-serialno').startswith('emulator-'):
        raise RuntimeError('Expected exactly one test emulator')
    if not any(shell('getprop',p)=='1' for p in ('ro.boot.qemu','ro.kernel.qemu')):
        raise RuntimeError('Refusing a physical device')
    if {d['ifname'] for d in json.loads(subprocess.check_output(['ip','-j','link','show']))}!={'lo'}:
        raise RuntimeError('Expected a loopback-only host network namespace')

def trial(srv,payload,h,token,root,desired_cold,traced=False, resume_ms=0, throttle=0):
    n.COMMAND=f'{token:032x}';n.SESSION=f'{token+10000:032x}'
    state=TrialState(payload);state.start_position=resume_ms;state.reports=Reports();state.events=[];state.throttle=throttle
    srv.state=state
    root.mkdir();remote=None
    if desired_cold:shell('am','force-stop',n.APP)
    before=pid()
    row={'scheduledCold':desired_cold,'processBefore':before,'height':h,'traced':traced,'startPositionMs':state.start_position,'controlledRangeDelayPer64KiB':throttle}
    # Separate diagnostic traces from metric trials. --latency / screenshot / dumps do not run before the timing report.
    start_ns=None
    try:
        if traced:
            dump(root/'clock-before.json',clock_brackets())
            remote=start_trace(root)
        if bool(before)==desired_cold:raise RuntimeError('cold/warm precondition failed')
        if before:shell('dumpsys','gfxinfo',n.APP,'reset')
        start_ns=mono()
        out=shell('am','start','-W','--user','current','-n',n.APP+'/.TvPlayback','-a','dev.hck.tv.PLAY_PERSONAL','--es','commandId',n.COMMAND)
        (root/'activity.txt').write_text(out)
        if 'Status: ok' not in out or 'Error' in out:raise RuntimeError(out)
        row['launchState']=re.findall(r'LaunchState: (\S+)',out)
        row['totalTimeMs']=[int(x) for x in re.findall(r'TotalTime: (\d+)',out)]
        def started():
            with state.lock:
                if any(r[0]=='failed' for r in state.reports):raise RuntimeError('player reports '+repr(state.reports[-1]))
                return state.reported('playing')
        n.wait_for(started,'no first rendering callback',42)
        with state.lock:
            i=next(i for i,r in enumerate(state.reports) if r[0]=='playing')
            report=state.reports[i]; ts=state.reports.ns[i]
            if report[3]!=h or not report[4] or not state.ranges:raise AssertionError(('missing height/frame/real range',report))
            times=next(t for t in state.timings if t[0]=='playing')
            row.update(hostToPlayingReportMs=(ts-start_ns)/1e6,nativeSessionToRenderingCallbackMs=times[1],frameFlag=report[4])
        # Decode not inferred from command success. Bound the visible synthetic pattern by a real framebuffer snapshot.
        for attempt in range(4):
            raw=subprocess.check_output(['adb','exec-out','screencap','-p'],timeout=15); capture_done=mono()
            image=Image.open(io.BytesIO(raw))
            if markers(image):
                row['hostToConfirmedPixelsUpperMs']=(capture_done-start_ns)/1e6
                row['framebufferSize']=list(image.size)
                row['framebufferSha256']=hashlib.sha256(raw).hexdigest()
                (root/'screen.png').write_bytes(raw)
                break
        else:
            (root/'no-expected-pixels.png').write_bytes(raw);raise AssertionError('callback without expected visible video pixels')
        current=pid()
        if not current or (before and before!=current):raise AssertionError('warm process changed during launch')
        row['processAfterLaunch']=current
        gfx=shell('dumpsys','gfxinfo',n.APP,'framestats');(root/'startup-gfx.txt').write_text(gfx)
        frames=parse_gfx(gfx);dump(root/'ui-frames.json',frames)
        row['validUIFrames']=len(frames)
        if not desired_cold and not traced:
            # Exactly the warm-input window, no screenshot/dump/telemetry during its commands.
            # After 2s of playback/startup settle; these are not the remote-transport pilot.
            time.sleep(2.2)
            shell('dumpsys','gfxinfo',n.APP,'reset')
            for key in ('22','21')*8:
                shell('input','keyevent',key);time.sleep(.10)
            time.sleep(.2)
            keyraw=shell('dumpsys','gfxinfo',n.APP,'framestats')
            (root/'warm-navigation-gfx.txt').write_text(keyraw)
            keyframes=parse_gfx(keyraw);dump(root/'warm-navigation-ui.json',keyframes)
            # gfxinfo's aggregate can include other windows; use window-level completed valid rows.
            row['warmNavigationRows']=len(keyframes)
            if not keyframes:raise AssertionError('no UI frames observed for warm D-pad input')
        if traced:
            layers=shell('dumpsys','SurfaceFlinger','--list');(root/'layers.txt').write_text(layers)
            # Avoid interpolating layer names in adb shell; use shlex.quote.
            import shlex
            for k,l in enumerate([l for l in layers.splitlines() if 'SurfaceView' in l and 'TvPlayback' in l and "'" not in l][:4]):
                (root/f'surface-latency-{k}.txt').write_text(l+'\n'+shell('dumpsys SurfaceFlinger --latency '+shlex.quote(l)))
        n.signal(state,'e'*32,'pause')
        if not state.reported('paused'):raise AssertionError('pause ACK without player report')
        n.signal(state,'f'*32,'seek',7000)
        if not any(x[0]=='paused' and abs(x[1]-7000)<=2000 for x in state.reports):raise AssertionError('seek ACK without observed position')
        n.signal(state,'1'*32,'play')
        n.wait_for(lambda:sum(x[0]=='playing' for x in state.reports)>=2,'resume ACK without playing',8)
        shell('input','keyevent','4');n.wait_for(lambda:state.reported('ended'),'did not end',12)
        row['outcome']='ok'
    except (Exception, subprocess.SubprocessError) as e:
        row.update(outcome='error',error=type(e).__name__+': '+str(e)[:1000])
        shell('am','force-stop',n.APP)
    finally:
        row['hostStartNs']=start_ns
        with state.lock:
            dump(root/'wire.json',{'events':list(state.events),'ranges':list(state.ranges),'reports':list(zip(state.reports.ns,state.reports)),'timings':list(state.timings),'controls':dict(state.finished)})
        if remote:
            dump(root/'clock-after.json',clock_brackets())
            time.sleep(13)
            subprocess.run(['adb','pull',remote,str(root/'startup.pftrace')],check=True,timeout=30)
    return row

def main():
    p=argparse.ArgumentParser();p.add_argument('--manifest',type=Path,required=True);p.add_argument('--out',type=Path,required=True)
    p.add_argument('--blocks',type=int,default=10);p.add_argument('--diagnostic',action='store_true')
    a=p.parse_args();verify_target()
    a.out.mkdir(parents=True,exist_ok=False)
    manifest=json.loads(a.manifest.read_text())
    for k in 'ABC':
        sha(manifest[k]['sha']);assert SHA(Path(manifest[k]['apk']))==manifest[k]['apkSha256']
    dump(a.out/'environment.json',{'products':manifest,'harness':subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),
       'fingerprint':shell('getprop','ro.build.fingerprint'),'renderer':shell('getprop','ro.hardware.egl'),'sdk':shell('getprop','ro.build.version.sdk'),
       'cpu':shell('getprop','ro.product.cpu.abi'),'wm':shell('wm','size'),'mem':shell('cat','/proc/meminfo').splitlines()[0]})
    rows=[]
    with tempfile.TemporaryDirectory() as td:
        tmp=Path(td);data=generate(tmp)
        dump(a.out/'fixtures.json',{str(h):{'sha256':hashlib.sha256(v).hexdigest(),'bytes':len(v),'fps':15} for h,v in data.items()})
        cert=tmp/'crt';key=tmp/'key'
        subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=NODE01-fixture','-keyout',str(key),'-out',str(cert)],check=True,capture_output=True)
        pin=hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest();ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(cert,key)
        with Lab(ctx) as srv:
            th=threading.Thread(target=srv.serve_forever,daemon=True);th.start();ADB('reverse','tcp:18761','tcp:18761')
            try:
                for b,v,steps in blocks(a.blocks):
                    ADB('install','-r','-t',manifest[v]['apk'],timeout=90);n.set_preferences(pin)
                    for j,(cold,h) in enumerate(steps):
                        token=(b*3+'ABC'.index(v))*5+j+1
                        label=f'{v}-{b:02}-{j}-{h}'
                        row=trial(srv,data[h],h,token,a.out/label,cold)
                        row.update(version=v,sha=manifest[v]['sha'],block=b,index=j);rows.append(row)
                        emit(a.out/'samples.jsonl',row);print(json.dumps(row),flush=True)
                if a.diagnostic:
                    # An extra traced cold run per version, never included in sample counts.
                    profiles=[('fresh',360,0,0),('resume',360,3000,0),('slow',1080,0,.125)]
                    if a.blocks<10:profiles=profiles[:1]
                    for p,(scenario,h,pos,delay) in enumerate(profiles):
                        for i,v in enumerate(ROTATIONS[p]):
                            ADB('install','-r','-t',manifest[v]['apk'],timeout=90);n.set_preferences(pin)
                            obs=trial(srv,data[h],h,1000+p*3+i,a.out/('trace-'+v+'-'+scenario),True,True,pos,delay)
                            emit(a.out/'traced.jsonl',dict(version=v,scenario=scenario,**obs))
            finally:
                srv.shutdown();ADB('reverse','--remove','tcp:18761')
    result={}
    for v in 'ABC':
        for cold in (True,False):
            group=[r for r in rows if r['version']==v and r['scheduledCold']==cold]
            ok=[r for r in group if r['outcome']=='ok']
            result[v+'-'+('cold' if cold else 'warm')]={'scheduled':len(group),'errors':len(group)-len(ok),**{k:distribution([r[k] for r in ok]) for k in ('hostToPlayingReportMs','nativeSessionToRenderingCallbackMs','hostToConfirmedPixelsUpperMs')}}
    dump(a.out/'summary.json',result)
    comparisons=[dict(field=f,cold=cold,**paired(rows,left,right,f,cold)) for left,right in [('A','B'),('B','C'),('A','C')]
                 for f in ('hostToPlayingReportMs','nativeSessionToRenderingCallbackMs','hostToConfirmedPixelsUpperMs') for cold in (True,False)]
    dump(a.out/'paired.json',comparisons)
    if any(r['outcome']!='ok' for r in rows):raise SystemExit('Some trials failed; inspect all outcomes (unsupported != passed)')

if __name__=='__main__':main()
