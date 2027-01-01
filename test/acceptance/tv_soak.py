#!/usr/bin/env python3
"""Real TV native player + actual ADB dispatch + production TvRemoteSession.
Only an isolated emulator, pinned localhost fixture and generated video.
"""
from pathlib import Path
import importlib.util
import hashlib, json, os, re, ssl, subprocess, tempfile, threading, time, sys
import http.server
from collections import Counter

ROOT=Path(__file__).resolve().parents[2]
spec=importlib.util.spec_from_file_location('playback_fixture',ROOT/'test/tv-native-playback-emulator.py')
native=importlib.util.module_from_spec(spec);spec.loader.exec_module(native)
BASE=ROOT/'build/acceptance-soak'
MODE=sys.argv[1] if len(sys.argv)==2 else 'full'
if MODE not in ('smoke','full') or len(sys.argv)>2:raise ValueError('Expected smoke or full')
SMOKE=MODE=='smoke'
OUT=BASE/'smoke' if SMOKE else BASE
OUT.mkdir(parents=True,exist_ok=True)
LOCK=threading.Lock()
def emit(file,row):
    with LOCK, (OUT/file).open('a',encoding='utf8') as stream:
        stream.write(json.dumps({'mono':time.monotonic(),**row},ensure_ascii=False)+'\n')

def adb(*args,timeout=30,input=None):return native.adb(*args,timeout=timeout,input=input)
def top():
    return next((line for line in adb('shell','dumpsys','activity','activities').splitlines() if ('mResumedActivity' in line or 'topResumedActivity' in line) and 'ActivityRecord{' in line),'')
def wait_for(fn,label,seconds=25):return native.wait_for(fn,label,seconds)
def focus():
    adb('shell','rm','-f','/sdcard/node01-soak.xml')
    got=adb('shell','uiautomator','dump','--compressed','/sdcard/node01-soak.xml',timeout=20)
    if 'dumped to:' not in got:raise AssertionError('No fresh focus dump')
    import xml.etree.ElementTree as ET
    tree=ET.fromstring(adb('shell','cat','/sdcard/node01-soak.xml'))
    return next((r.get('content-desc') or r.get('text') or '' for r in tree.iter('node') if r.get('focused')=='true' and r.get('package')==native.APP),'')
def shot(name):
    (OUT/(name+'.png')).write_bytes(subprocess.check_output(['adb','exec-out','screencap','-p'],timeout=20))

class TimedReports(list):
    def __init__(self):super().__init__();self.clock=[]
    def append(self,report):
        super().append(report);self.clock.append(time.monotonic())
def timed_state(payload):
    state=native.State(payload);state.reports=TimedReports();return state

class Remote:
    def __init__(self):
        self.p=subprocess.Popen(['java','-ea','-cp',str(ROOT/'build/acceptance-classes'),'dev.hck.homecinema.RemoteSoak'],stdin=subprocess.PIPE,stdout=subprocess.PIPE,text=True,bufsize=1)
        self.n=0
    def send(self,value):
        self.p.stdin.write(str(value)+'\n');self.p.stdin.flush()
        import select
        if not select.select([self.p.stdout],[],[],12)[0]:raise TimeoutError('Remote command response')
        reply=self.p.stdout.readline().strip()
        if value=='reconnect':
            if not reply.startswith('reconnected '):raise AssertionError(reply)
        else:
            self.n+=1
            if not re.fullmatch(r'ack '+str(self.n)+' '+str(value)+r' [0-9]+ [0-9]+ (true|false)',reply):raise AssertionError(reply)
            _,seq,k,ms,cold,warm=reply.split()
            emit('remote.jsonl',{'seq':int(seq),'key':int(k),'ms':int(ms),'connectMs':int(cold),'warm':warm=='true'})
    def close(self):
        try:
            self.p.stdin.write('quit\n');self.p.stdin.flush();self.p.wait(5)
        except (BrokenPipeError,subprocess.TimeoutExpired):self.p.kill();self.p.wait()
        finally:self.p.stdin.close();self.p.stdout.close()

def telemetry(phase):
    row={'phase':phase}
    for name,args in {'meminfo':('shell','dumpsys','meminfo',native.APP),
                      'cpu':('shell','dumpsys','cpuinfo'),
                      'df':('shell','df','/data'),
                      'framespace':('shell','dumpsys','gfxinfo',native.APP,'framestats'),
                      'proc':('shell','run-as',native.APP,'sh','-c', "'for p in $(pidof dev.hck.tv); do echo PID=$p; cat /proc/$p/status; echo FD; ls /proc/$p/fd | wc -l; cat /proc/$p/io; cat /proc/$p/stat; done; du -sk cache files shared_prefs'")}.items():
        try:row[name]=adb(*args,timeout=15)
        except Exception as e:row[name+'_error']=type(e).__name__
    emit('tv-resource.jsonl',row)

def sampler(stop):
    while not stop.is_set():
        telemetry('work')
        stop.wait(30)

def main():
    # Reject real attached Android devices and network namespace leaks.
    devices=adb('devices').splitlines()[1:]
    assert len(devices)==1 and re.fullmatch(r'emulator-\d+\s+device',devices[0]),devices
    assert adb('shell','getprop','ro.kernel.qemu')=='1'
    for family in ('-4','-6'):
        assert not subprocess.check_output(['ip',family,'route','show','default']).strip()
    mem=adb('shell','cat','/proc/meminfo')
    (OUT/'tv-environment.json').write_text(json.dumps({'meminfo':mem,'api':adb('shell','getprop','ro.build.version.sdk'),'abi':adb('shell','getprop','ro.product.cpu.abi'),'kind':os.environ.get('NODE01_EMULATOR_KIND','unknown')}))
    with tempfile.TemporaryDirectory(prefix='node01-local-tv-soak-') as name:
        temp=Path(name);video=temp/'fixture.mp4';cert=temp/'cert';key=temp/'key'
        subprocess.run(['ffmpeg','-hide_banner','-loglevel','error','-y','-f','lavfi','-i','testsrc2=size=640x360:rate=15','-t','105','-an','-c:v','libx264','-preset','ultrafast','-crf','25','-pix_fmt','yuv420p','-g','15','-threads','2','-movflags','+faststart',str(video)],check=True)
        subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=NODE01-soak','-keyout',str(key),'-out',str(cert)],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=True)
        pin=hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()
        payload=video.read_bytes()
        server=http.server.ThreadingHTTPServer(('127.0.0.1',18761),native.Handler)
        ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(cert,key);server.socket=ctx.wrap_socket(server.socket,server_side=True)
        state=timed_state(payload);server.state=state
        thread=threading.Thread(target=server.serve_forever,daemon=True);thread.start()
        remote=Remote();stop=threading.Event()
        sampler_thread=threading.Thread(target=sampler,args=(stop,),daemon=True)
        try:
            adb('reverse','tcp:18761','tcp:18761')
            native.set_preferences(pin)
            adb('shell','wm','size','1280x720');adb('shell','wm','density','213')
            adb('shell','am','start','-W','-n','dev.hck.tv/.TvHome')
            wait_for(lambda:'TvHome' in top(),'cold Hub start failed')
            telemetry('baseline')
            sampler_thread.start()
            if not SMOKE:
                (BASE/'tv-full-prepared.ok').touch()
                def search_ready():
                    if (BASE/'search-full.failed').exists():raise AssertionError('Search full failed')
                    return (BASE/'search-full-prepared.ok').exists()
                wait_for(search_ready,'Search full preparation failed',300)
            beginning=time.monotonic();active=0;reconnects=0
            cycles=2 if SMOKE else 50;reconnect_target=2 if SMOKE else 30
            commands_per_cycle=5 if SMOKE else 20;position_delta=5000 if SMOKE else 75000
            for i in range(1,cycles+1):
                # No force-stop between cycles: leaked resources stay observable.
                if i<=reconnect_target:
                    # Actual local TCP redirection is cut and restored; the
                    # production remote lease separately rejects the old epoch.
                    adb('reverse','--remove','tcp:18761')
                    assert 'tcp:18761' not in adb('reverse','--list')
                    remote.send('reconnect')
                    adb('reverse','tcp:18761','tcp:18761')
                    assert 'tcp:18761' in adb('reverse','--list')
                if i in (1,10,20,30,40,50):
                    # Visible focus sample through the very same remote dispatch.
                    adb('shell','am','start','-W','-n','dev.hck.tv/.TvHome')
                    wait_for(lambda:'TvHome' in top(),'TV Hub not foreground')
                    if not focus().startswith('Кинотеатр'):
                        # Reset focus with two separately counted direction commands.
                        remote.send(19);remote.send(19)
                        used=2
                    else:used=0
                    assert focus().startswith('Кинотеатр')
                    t=time.monotonic();remote.send(20);label=focus()
                    assert label.startswith('Файлы'),label
                    emit('focus.jsonl',{'cycle':i,'visibleUpperBoundMs':(time.monotonic()-t)*1000,'expected':'Файлы'})
                    shot(f'focus-{i}')
                    remote.send(19);assert focus().startswith('Кинотеатр')
                    used+=2
                else:used=0

                # Previous ended/report and actual exit verified before changing tokens.
                native.COMMAND=f'{i:032x}';native.SESSION=f'{100000+i:032x}'
                state=timed_state(payload);server.state=state
                start=time.monotonic()
                result=adb('shell','am','start','-W','--user','current','-n','dev.hck.tv/.TvPlayback','-a','dev.hck.tv.PLAY_PERSONAL','--es','commandId',native.COMMAND)
                assert 'Error' not in result and 'Exception' not in result,result
                wait_for(lambda:state.reported('playing'),'No first native frame',45)
                with state.lock:
                    first=[(r,t) for r,t in zip(state.reports,state.reports.clock) if r[0]=='playing' and r[3]==360 and r[4]>0]
                    assert first and state.ranges, state.reports
                    first_ms=first[0][0][1];active_start=first[0][1]
                started=time.monotonic()
                # 20 total commands per cycle, including sample focus navigation.
                # DPAD left/right while playing reveals overlay without pause/seek.
                for j in range(commands_per_cycle-used):
                    remote.send(21 if j%2==0 else 22)
                def progressing():
                    with state.lock:
                        if any(r[0]=='failed' for r in state.reports):raise AssertionError(state.reports)
                        return any(r[0]=='playing' and r[4]>0 and r[3]==360 and r[1]>=first_ms+position_delta for r in state.reports)
                wait_for(progressing,'No sustained native position progression',35 if SMOKE else 100)
                # Additional confirmation of real active wall time, not just seek.
                with state.lock:
                    completed=next((r,t) for r,t in zip(state.reports,state.reports.clock)
                                   if r[0]=='playing' and r[4]>0 and r[3]==360 and r[1]>=first_ms+position_delta)
                    active_end=completed[1];advanced=(completed[0][1]-first_ms)/1000
                cycle_active=min(active_end-active_start,advanced)
                active+=cycle_active
                assert cycle_active>=(4 if SMOKE else 74)
                if i in (1,25,50):shot(f'play-{i}')
                adb('shell','input','keyevent','4')
                wait_for(lambda:state.reported('ended'),'No terminal report',20)
                wait_for(lambda:bool(top()) and 'TvPlayback' not in top(),'TV playback still foreground',20)
                if i<=reconnect_target:reconnects+=1
                with state.lock:
                    emit('playback.jsonl',{'cycle':i,'firstFrameObservationMs':(started-start)*1000,'activeSeconds':cycle_active,'activeStartMono':active_start,'activeEndMono':active_end,'positionAdvancedSeconds':advanced,'reportMono':state.reports.clock,'stopObservationMs':(time.monotonic()-active_end)*1000,'reports':state.reports,'timings':state.timings,'ranges':state.ranges,'reconnectVerified':i<=reconnect_target})
            total=time.monotonic()-beginning
            assert reconnects==reconnect_target and remote.n==cycles*commands_per_cycle
            if not SMOKE:assert active>=3600 and total>=3600
            (OUT/'tv-summary.json').write_text(json.dumps({'mode':MODE,'playbackCycles':cycles,'renderedHeight':360,'remoteCommands':remote.n,'reconnects':reconnects,'activeSeconds':active,'startMono':beginning,'endMono':time.monotonic(),'wallSeconds':total,'scope':'Android TV/AOSP emulator; synthetic phone transport; real MediaPlayer; production TvRemoteSession + ADB CLI adapter'}))
            if not SMOKE:(BASE/'tv-full-complete.ok').touch()
        finally:
            stop.set()
            if sampler_thread.is_alive():sampler_thread.join(90)
            remote.close()
            try:
                telemetry('after-stop')
                adb('shell','am','force-stop',native.APP)
                time.sleep(20);telemetry('after-process-stop')
                (OUT/'tv-logcat.txt').write_text(adb('logcat','-d','-t','600','AndroidRuntime:E','ActivityTaskManager:I','*:S'))
            finally:
                try:adb('reverse','--remove','tcp:18761')
                finally:server.shutdown();server.server_close()
if __name__=='__main__':main()
