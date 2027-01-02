#!/usr/bin/env python3
"""New TV Files recovery gates on a disposable, isolated Android emulator.
Use an ephemeral TLS peer pinned by the app and the real D-pad/Activity. No phone or external route.
Run after first install/clear, before the separate saved-file proof.
"""
import hashlib, http.server, importlib.util, json, os, pathlib, ssl, subprocess, tempfile, threading, time, xml.etree.ElementTree as ET
P=pathlib.Path(__file__).resolve().with_name('tv-offline-receipt-emulator.py')
sp=importlib.util.spec_from_file_location('fixture',P); f=importlib.util.module_from_spec(sp);sp.loader.exec_module(f)
out=pathlib.Path(os.environ.get('NODE01_UX_TV_OUT','build/tv-hub-emulator/ux-states'));out.mkdir(parents=True,exist_ok=True)
def xml():
    f.adb('shell','uiautomator','dump','/data/local/tmp/node01-ux.xml')
    return ET.fromstring(f.adb('shell','cat','/data/local/tmp/node01-ux.xml'))
def observe(tag,action,message):
    end=time.monotonic()+22
    while time.monotonic()<end:
        tree=xml(); nodes=tree.iter('node')
        focused='';texts=[]
        for n in nodes:
            t=n.get('text','');texts.append(t)
            if n.get('focused')=='true':focused=t
        if (focused.startswith(action+'  ›') or focused==action) and any(message in t for t in texts):
            (out/(tag+'.xml')).write_bytes(ET.tostring(tree,encoding='utf-8'))
            (out/(tag+'.png')).write_bytes(f.adb('exec-out','screencap','-p',binary=True))
            if tag=='unpaired':
                assert focused=='Назад'
            return texts
        time.sleep(.1)
    raise AssertionError((tag,action,message,focused,texts))
def enter(pin=None):
    f.adb('shell','am','force-stop',f.APP)
    if pin: f.prefs(pin)
    f.adb('shell','am','start','-W','-n',f.APP+'/.TvHome')
    observe('hub','Кинотеатр','Кинотеатр')
    f.adb('shell','input','keyevent','20');f.adb('shell','input','keyevent','23')
def main():
    f.preflight()
    statuses=[]; fail=[]
    def attempt(name,fn):
        try: fn(); statuses.append((name,'PASS'))
        except Exception as e: statuses.append((name,'FAIL',str(e)));fail.append(name)
    def empty():
        enter(); rows=observe('unpaired','Назад','Телевизор ещё не привязан')
        assert 'Проверить предложение' not in rows;f.adb('shell','input','keyevent','4')
        observe('back','Файлы','Кинотеатр')
    attempt('unpaired',empty)
    class Handler(f.Handler):
        def do_GET(self):
            if self.path!='/tv-file/offer': return self.reply(404,b'{}','application/json')
            if self.headers.get('X-Device')!=f.TV or self.headers.get('X-Access')!=f.KEY:
                return self.reply(403,b'{}','application/json')
            with lock: hits.append(mode[0]); c=mode[0]
            self.reply(c,b'{}','application/json')
    with tempfile.TemporaryDirectory() as d:
        d=pathlib.Path(d);cert=d/'cert';key=d/'key'
        subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=fixture','-keyout',str(key),'-out',str(cert)],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        pin=hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()
        hits=[];lock=threading.Lock();mode=[403]
        srv=http.server.ThreadingHTTPServer(('127.0.0.1',f.PORT),Handler);tls=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);tls.load_cert_chain(cert,key)
        srv.socket=tls.wrap_socket(srv.socket,server_side=True);threading.Thread(target=srv.serve_forever,daemon=True).start()
        try:
            f.adb('reverse',f'tcp:{f.PORT}',f'tcp:{f.PORT}')
            def forbidden():
                enter(pin);rows=observe('denied','Назад','не разрешил')
                assert 'Проверить предложение' not in rows and hits==[403],hits
            attempt('forbidden',forbidden)
            def retry():
                mode[0]=503;start=len(hits);enter(pin);observe('temporary','Проверить предложение','связ')
                assert hits[start:]==[503];mode[0]=200
                f.adb('shell','input','keyevent','23');observe('empty','Проверить предложение','Нет предложения')
                assert hits[start:]==[503,200],hits
            attempt('temporary -> manual retry -> no offer',retry)
        finally:
            f.adb('shell','am','force-stop',f.APP);f.adb('reverse','--remove',f'tcp:{f.PORT}');srv.shutdown();srv.server_close()
    (out/'results.json').write_text(json.dumps(statuses,ensure_ascii=False,indent=2))
    print(statuses);assert not fail,fail
if __name__=='__main__':main()
