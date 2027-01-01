"""Pinned TorrServer semantic RED contract only; no tracker, peer, media or external traffic."""
import json, pathlib, subprocess, sys, tempfile, time, urllib.error, urllib.request

exe=pathlib.Path(sys.argv[1]).resolve();out=pathlib.Path(sys.argv[2]).resolve()
for family in ('-4','-6'):
    assert not subprocess.check_output(['ip',family,'route','show','default']).strip()
links=subprocess.check_output(['ip','-brief','link'],text=True).splitlines()
assert len(links)==1 and links[0].startswith('lo'),links
port=18090;origin=f'http://127.0.0.1:{port}';headers={'Authorization':'Basic aG9tZTpmaXh0dXJl'}
# Explicit no-peer mode and fixed local route. No external reachability possible in namespace.
with tempfile.TemporaryDirectory() as tmp:
    root=pathlib.Path(tmp)
    (root/'accs.db').write_text('{"home":"fixture"}')
    (root/'settings.json').write_text(json.dumps({'BitTorr':{'StoreSettingsInJson':True,'CacheSize':16*1024*1024,'ReaderReadAHead':20,
        'DisableDHT':True,'DisablePEX':True,'DisableUPNP':True,'DisableUTP':True,'EnableIPv6':False,'EnableDLNA':False,'EnableBonjour':False,
        'EnableLPD':False,'EnableRutorSearch':False,'EnableTorznabSearch':False,'TrackersListURL':'http://127.0.0.1:18093/fixture'}}))
    with (out/'daemon.log').open('wb') as log:
        proc=subprocess.Popen([str(exe),'--ip','127.0.0.1','--port',str(port),'--httpauth','--path',tmp,'--torrentaddr','127.0.0.1:18091'],stdout=log,stderr=log)
        try:
            for i in range(60):
                if proc.poll() is not None: raise RuntimeError('daemon exited before echo')
                try:
                    req=urllib.request.Request(origin+'/echo',headers=headers)
                    with urllib.request.urlopen(req,timeout=1) as r:
                        if r.status==200: break
                except OSError: time.sleep(.25)
            else: raise RuntimeError('daemon did not start')
            miss=urllib.request.Request(origin+'/torrents',data=json.dumps({'action':'get','hash':'d'*40}).encode(),headers={**headers,'Content-Type':'application/json'})
            try:
                with urllib.request.urlopen(miss,timeout=3):raise AssertionError('new daemon unexpectedly has synthetic hash')
            except urllib.error.HTTPError as error:
                with error:
                    body=error.read(1);assert error.code==404 and body==b'',(error.code,len(body))
            print('Pinned TorrServer: authenticated exact missing hash HTTP 404, zero bytes, no ADD PASS',flush=True)
        finally:
            proc.terminate()
            try:proc.wait(5)
            except subprocess.TimeoutExpired:proc.kill();proc.wait()
