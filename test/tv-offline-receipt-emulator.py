#!/usr/bin/env python3
"""Disposable official Android emulator only; no external routes or real users. Exact bytes + UI/display + restart/reboot proof."""
import argparse, hashlib, http.server, json, os, pathlib, ssl, subprocess, tempfile, threading, time, xml.etree.ElementTree as ET
APP='dev.hck.tv'; RUNNER='dev.hck.tv.test/dev.hck.tv.test.HubInstrumentation'; PORT=18761
TV='a'*32; KEY='b'*64; TICKET='c'*43

def adb(*args,timeout=60,input=None,binary=False):
    p=subprocess.run(['adb',*args],input=input,timeout=timeout,check=True,stdout=subprocess.PIPE,stderr=subprocess.PIPE)
    return p.stdout if binary else p.stdout.decode(errors='replace').strip()
def wait(fn,label,seconds=120):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        try:
            if fn():return
        except subprocess.CalledProcessError: pass
        time.sleep(.5)
    raise AssertionError(label)
class State:
    def __init__(self,data):
        self.data=data;self.sha=hashlib.sha256(data).hexdigest();self.lock=threading.Lock();self.phase='offer';self.requests=[];self.offline=False
    def snapshot(self):
        with self.lock:return list(self.requests)
class Handler(http.server.BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def log_message(self,*args):pass
    def reply(self,status,data,mime):
        self.send_response(status);self.send_header('Content-Type',mime);self.send_header('Content-Length',str(len(data)));self.send_header('Cache-Control','no-store');self.send_header('Connection','close');self.end_headers();self.wfile.write(data);self.close_connection=True
    def do_GET(self):
        s=self.server.state
        with s.lock:
            valid=self.headers.get('X-Device')==TV and self.headers.get('X-Access')==KEY
            path=self.path if self.path in ('/tv-file/offer','/tv-file/body','/tv-file/verify') else 'other'
            s.requests.append({'path':path,'authorized':valid,'offline':s.offline})
            if not valid or s.offline:return self.reply(403,b'Forbidden','text/plain')
            if path=='/tv-file/offer':
                row={'name':'fixture.mp4','size':len(s.data),'mime':'video/mp4','ticket':TICKET} if s.phase=='offer' else {}
                return self.reply(200,json.dumps(row,separators=(',',':')).encode(),'application/json')
            if path=='/tv-file/body' and s.phase=='offer' and self.headers.get('X-File-Ticket')==TICKET and self.headers.get('Range') is None:
                s.phase='body'
                return self.reply(200,s.data,'video/mp4')
            if path=='/tv-file/verify' and s.phase=='body' and self.headers.get('X-File-Ticket')==TICKET and self.headers.get('X-File-Digest')==s.sha:
                s.phase='verified';return self.reply(200,b'{}','application/json')
            return self.reply(403,b'Forbidden','text/plain')
def preflight():
    assert os.environ.get('NODE01_PR03_DISPOSABLE')=='1','explicit disposable test opt-in required'
    devices=[line.split() for line in adb('devices').splitlines()[1:] if line.strip()]
    assert len(devices)==1 and devices[0][0].startswith('emulator-') and devices[0][1]=='device',devices
    assert adb('shell','getprop','ro.kernel.qemu')=='1','not an emulator'
    # The existing workflow enters a network namespace with only loopback before running tests.
    links=pathlib.Path('/sys/class/net');assert {x.name for x in links.iterdir()}=={'lo'},'host must have no external network interface'
    files=adb('shell','run-as',APP,'sh','-c','"ls -A files/tv-receipt 2>/dev/null || true"')
    assert not files,'refuse any pre-existing receipt'
    return devices[0][0]
def prefs(pin):
    xml=ET.Element('map');ET.SubElement(xml,'string',name='home').text=json.dumps({'host':'127.0.0.1','id':TV,'key':KEY,'pin':pin},separators=(',',':'));ET.SubElement(xml,'string',name='profile').text='{"rev":12}'
    adb('shell','am','force-stop',APP);adb('shell','-T',"run-as dev.hck.tv sh -c 'mkdir -p shared_prefs && cat > shared_prefs/hc.xml'",input=ET.tostring(xml,encoding='utf-8',xml_declaration=True))
def instrument(mode,marker,root,name):
    raw=adb('shell','am','instrument','-r','-w','-e','node01OfflineFileMode',mode,RUNNER,timeout=140)
    (root/(name+'.txt')).write_text(raw);assert 'INSTRUMENTATION_CODE: -1' in raw and marker in raw,raw
    return next(l for l in raw.splitlines() if marker in l)
def digest_file():return hashlib.sha256(adb('exec-out','run-as',APP,'cat','files/tv-receipt/fixture.mp4',binary=True,timeout=30)).hexdigest()
def main():
    p=argparse.ArgumentParser();p.add_argument('--out',default='build/tv-offline-files');a=p.parse_args();out=pathlib.Path(a.out);out.mkdir(parents=True,exist_ok=True)
    serial=preflight();assert os.environ.get('NODE01_PR03_VARIANT') in ('D','P');evidence={'variant':os.environ['NODE01_PR03_VARIANT'],'font_scale':adb('shell','settings','get','system','font_scale'),'serial':serial,'sha':subprocess.check_output(['git','rev-parse','HEAD'],text=True).strip(),'phases':{},'fixture_kind':'synthetic silent H264 1080p 15fps, 4 colors, 40 sec'}
    with tempfile.TemporaryDirectory(prefix='node01-offline-receipt-') as td:
        td=pathlib.Path(td);clip=td/'fixture.mp4';cert=td/'cert.pem';key=td/'key.pem'
        cmd=['ffmpeg','-hide_banner','-loglevel','error','-nostdin','-y']
        for color in ('red','lime','blue','yellow'):cmd+=['-f','lavfi','-i',f'color=c={color}:s=1920x1080:r=15:d=10']
        cmd+=['-filter_complex','[0:v][1:v][2:v][3:v]concat=n=4:v=1:a=0[v]','-map','[v]','-an','-c:v','libx264','-preset','ultrafast','-pix_fmt','yuv420p','-b:v','1M','-minrate','1M','-maxrate','1M','-bufsize','2M','-x264-params','nal-hrd=cbr','-g','15','-threads','2','-movflags','+faststart',str(clip)]
        subprocess.run(cmd,check=True,timeout=120)
        state=State(clip.read_bytes());assert 512*1024<len(state.data)<20*1024*1024,len(state.data);evidence.update(fixture_sha256=state.sha,fixture_bytes=len(state.data))
        subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=NODE01-offline-fixture','-keyout',str(key),'-out',str(cert)],stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL,check=True)
        pin=hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest();server=http.server.ThreadingHTTPServer(('127.0.0.1',PORT),Handler);server.state=state;ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.minimum_version=ssl.TLSVersion.TLSv1_2;ctx.load_cert_chain(cert,key);server.socket=ctx.wrap_socket(server.socket,server_side=True);threading.Thread(target=server.serve_forever,daemon=True).start();running=True
        try:
            adb('reverse',f'tcp:{PORT}',f'tcp:{PORT}');prefs(pin)
            evidence['phases']['receive']=instrument('receive_base' if os.environ['NODE01_PR03_VARIANT']=='D' else 'receive','TV_FILE_UI_RECEIVED',out,'receive');assert state.phase=='verified';assert digest_file()==state.sha
            with state.lock:
                counts=[r['path'] for r in state.requests if r['authorized']];assert counts.count('/tv-file/body')==counts.count('/tv-file/verify')==1,counts
                state.offline=True;before=len(state.requests);state.data=b'' # source disappears; keep denying/counting GET for test
            # After force-stop, local playback must not contact a reachable but unavailable source at all.
            adb('shell','am','force-stop',APP)
            evidence['phases']['offline_process_restart']=instrument('play','TV_FILE_OFFLINE_PLAY_PASS',out,'offline_process_restart');assert digest_file()==state.sha
            assert len(state.snapshot())==before,'unexpected GET on saved path';evidence['offline_get_count']=0
            # Hard disconnect. No host source, no reverse route, and actual guest reboot (not just Activity restart).
            adb('shell','am','force-stop',APP);adb('reverse','--remove',f'tcp:{PORT}');server.shutdown();server.server_close();running=False
            old_boot=adb('shell','cat','/proc/sys/kernel/random/boot_id');adb('reboot',timeout=40);adb('wait-for-device',timeout=180)
            wait(lambda:adb('shell','getprop','sys.boot_completed')=='1' and adb('shell','cat','/proc/sys/kernel/random/boot_id')!=old_boot,'actual reboot not completed',180)
            adb('shell','input','keyevent','82');assert digest_file()==state.sha
            evidence['phases']['offline_reboot']=instrument('play','TV_FILE_OFFLINE_PLAY_PASS',out,'offline_reboot');assert digest_file()==state.sha
            evidence['result']='PASS';print(json.dumps(evidence,ensure_ascii=False))
        finally:
            evidence['requests']=state.snapshot();(out/'proof.json').write_text(json.dumps(evidence,indent=2,ensure_ascii=False));
            if running:server.shutdown();server.server_close()
            try:adb('shell','am','force-stop',APP)
            except Exception:pass
            try:adb('reverse','--remove',f'tcp:{PORT}')
            except Exception:pass
            # Fixture intentionally retained for postmortem; dispose of this emulator after test.
if __name__=='__main__':main()
