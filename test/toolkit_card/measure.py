#!/usr/bin/env python3
"""Read-only product observation on two deliberately isolated userdebug AVDs. No real TV/phone."""
import contextlib, hashlib, http.server, importlib.util, json, math, os, re, socket, socketserver, select, ssl, subprocess, sys, tempfile, threading, time, xml.etree.ElementTree as ET
from pathlib import Path
PH,TV='emulator-5554','emulator-5556'; HP,TP='dev.hck.homecinema','dev.hck.tv'
NAME='TCL TOOLKIT LAB'; HD='Мой телевизор'
def addlog(d,o):
 with (d/'events.jsonl').open('a') as f:f.write(json.dumps({'t':time.monotonic(),**o},ensure_ascii=False)+'\n')
def adb(s,*a,data=None,timeout=45,raw=False):
 if s not in (PH,TV):raise ValueError('serial not allowed')
 cmd=['adb','-s',s,*map(str,a)]
 x=subprocess.run(cmd,input=data,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=timeout)
 if x.returncode:raise RuntimeError(('adb',s,a[:3],x.stderr.decode(errors='replace')[-350:]))
 return x.stdout if raw else x.stdout.decode(errors='replace').strip()
def sh(s,*a,**kw):return adb(s,'shell',*a,**kw)
def retry(f,sec=40):
 end=time.monotonic()+sec; last=None
 while time.monotonic()<end:
  try:
   result=f()
   if result:return result
  except (RuntimeError,ET.ParseError,subprocess.TimeoutExpired) as e:last=e
  time.sleep(.25)
 raise AssertionError(('timed out',str(last)))
def ui():
 sh(PH,'uiautomator','dump','/data/local/tmp/toolkit-ui.xml',timeout=12)
 return ET.fromstring(adb(PH,'exec-out','cat','/data/local/tmp/toolkit-ui.xml',raw=True))
def tokens(n):return [t.strip() for k in ('text','content-desc') for t in n.get(k,'').splitlines() if t.strip()]
def words(root):return {t for n in root.iter() for t in tokens(n)}
def tab(tree,title):
 for n in tree.iter():
  t=tokens(n)
  if title in t and any(' of ' in v or ' из ' in v for v in t):return center(n)
 raise AssertionError(('bottom tab missing',title,sorted(words(tree))[:40]))
def center(n):
 x,y,X,Y=map(int,re.findall(r'\d+',n.attrib['bounds']));return ((x+X)//2,(y+Y)//2)
def tap(p):sh(PH,'input','tap',*p)
def checked(variant,tree):
 t=words(tree)
 if NAME not in t:return False
 if variant=='D1':return HD in t and 'Пульт' in t
 return HD not in t and 'ПРИЛОЖЕНИЕ НА ТВ' in t
def capture(d,p,tree):
 (d/(p+'.xml')).write_bytes(ET.tostring(tree,encoding='utf-8'));(d/(p+'.png')).write_bytes(adb(PH,'exec-out','screencap','-p',raw=True))
def seed():
 root=ET.Element('map')
 for k,v in {'tvs':[{'id':'a'*32,'name':NAME,'host':'10.0.2.2','port':48271,'installed':True}],
             'deviceScope':{'id':'a'*32,'global':False}}.items():
  ET.SubElement(root,'string',name=k).text=json.dumps(v,ensure_ascii=False)
 xml=ET.tostring(root,encoding='utf-8',xml_declaration=True)
 path='/data/user/0/'+HP
 sh(PH,'am','force-stop',HP)
 owner=sh(PH,'stat','-c',"'%u:%g'",path)
 if not re.fullmatch(r'\d+:\d+',owner):raise AssertionError(('owner',owner))
 script=f'mkdir -p {path}/shared_prefs && cat > {path}/shared_prefs/hc.xml && chown {owner} {path}/shared_prefs {path}/shared_prefs/hc.xml && chmod 770 {path}/shared_prefs && chmod 600 {path}/shared_prefs/hc.xml && restorecon -RF {path}/shared_prefs'
 adb(PH,'shell','-T',script,data=xml)
 assert sh(PH,'cat',path+'/shared_prefs/hc.xml')==xml.decode()
def open_phone():
 z=sh(PH,'am','start','-W','-n',HP+'/.MainActivity')
 assert 'Error' not in z and 'Exception' not in z,z
 def ready():
  tree=ui()
  return tree if 'ТВ' in words(tree) and 'Дом' in words(tree) else None
 return retry(ready)
def frame_rows(txt):
 rows={}
 for block in txt.split('---PROFILEDATA---')[1::2]:
  lines=[line.strip() for line in block.strip().splitlines() if line.strip()]
  if not lines:continue
  head=lines[0].strip(',').split(',')
  for line in lines[1:]:
   try:
    r={k:int(v) for k,v in zip(head,line.strip(',').split(','))}
    b,e=r['IntendedVsync'],r['FrameCompleted']
    if r['Flags']==0 and 0<b<e and e-b<60_000_000_000:rows[(b,e)]=(e-b)/1e6
   except (ValueError,KeyError):continue
 return rows
def observe_cmd(s,c):
 try:return sh(s,c)
 except (RuntimeError,subprocess.TimeoutExpired):return None
def sample_extras(s,p,uid,process_ids):
 sock=observe_cmd(s,'ss -H -ltnup')
 layer=observe_cmd(s,'dumpsys SurfaceFlinger --list')
 traffic=observe_cmd(s,'cat /proc/net/xt_qtaguid/stats')
 totals=None
 if traffic and traffic.startswith('idx '):
  valid=[]
  for line in traffic.splitlines()[1:]:
   q=line.split()
   if len(q)>=9 and q[3]==uid and q[2]=='0x0' and q[1]!='lo':valid.append([int(q[5]),int(q[6]),int(q[7]),int(q[8])])
  if valid:totals=[sum(c) for c in zip(*valid)]
 return {'listeners':None if sock is None or 'Permission denied' in sock else sorted(l.strip() for l in sock.splitlines() if p in l or any('pid='+i+',' in l for i in process_ids)),
         'surfaces':None if layer is None else [l for l in layer.splitlines() if p in l],
         'uidTrafficNonLoopback_rxBytes_rxPackets_txBytes_txPackets':totals,
         'cacheKiB':own_read(s,p,'du -sk /data/user/0/'+p+'/cache'),
         'cpuFreqKHz':observe_cmd(s,'cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq'),
         'thermalStatus':observe_cmd(s,'dumpsys thermalservice | grep -m1 "Thermal Status"')}
def own_read(s,p,command):
 # A debug TV receiver already authorizes run-as for its own UID. No root
 # request, SELinux change or access to unrelated app data on the TV.
 result=observe_cmd(s,command)
 if result is None and s==TV:result=observe_cmd(s,'run-as '+p+' '+command)
 return result
def snap(s,p):
 mem=observe_cmd(s,'dumpsys meminfo '+p) or '';m=re.search(r'TOTAL PSS:\s*([\d,]+)',mem)
 process=sh(s,'ps','-A','-o','PID,NAME').splitlines()
 ps=[]
 for l in process:
  a=l.split()
  if len(a)==2 and a[0].isdigit() and (a[1]==p or a[1].startswith(p+':')):ps.append((a[0],a[1]))
 proc={}
 for i,name in ps:
  per=observe_cmd(s,'dumpsys meminfo '+i) or '';pm=re.search(r'TOTAL PSS:\s*([\d,]+)',per)
  r={'pssKiB':int(pm[1].replace(',','')) if pm else None,'pid':int(i),'birth':None,'ticks':None,'threads':None,'rssKiB':None,'fd':None}
  stat=own_read(s,p,'cat /proc/'+i+'/stat')
  if stat:
   try:
    row=stat.rsplit(')',1)[1].split()
    r.update(birth=int(row[19]),ticks=int(row[11])+int(row[12]))
   except (ValueError,IndexError):pass
  status=own_read(s,p,'cat /proc/'+i+'/status') or ''
  for label,key in [('Threads','threads'),('VmRSS','rssKiB')]:
   v=re.search('^'+label+r':\s*(\d+)',status,re.M)
   if v:r[key]=int(v[1])
  fds=own_read(s,p,'ls -1 /proc/'+i+'/fd')
  if fds is not None and all(x.isdigit() for x in fds.splitlines()):r['fd']=len(fds.splitlines())
  proc[name]=r
 try:hz=int(sh(s,'getconf','CLK_TCK'))
 except (ValueError,RuntimeError,subprocess.TimeoutExpired):hz=None
 # Only package-attributable service/wakelock text, never substitute "zero" for unsupported sources.
 svctext=observe_cmd(s,'dumpsys activity services '+p)
 locktext=observe_cmd(s,'dumpsys power')
 svc=None if svctext is None or 'Permission Denial' in svctext else [x.strip() for x in svctext.splitlines() if 'ServiceRecord{' in x and p in x]
 locks=None if locktext is None or 'Permission Denial' in locktext else [x.strip() for x in locktext.splitlines() if ('WAKE_LOCK' in x or 'WakeLock{' in x) and p in x]
 uidtext=observe_cmd(s,'dumpsys package '+p) or ''
 uidmatch=re.search(r'\buserId=(\d+)\b',uidtext)
 uid=uidmatch[1] if uidmatch else None
 sampled=[x.get('pssKiB') for x in proc.values()]; totalPss=sum(sampled) if all(x is not None for x in sampled) and (sampled or m is None) else None
 return {'t':time.monotonic(),'ownedPackageProcessPssKiB':totalPss,'attribution':'processes named package or package:child only; isolated render/system excluded','pssKiB':int(m[1].replace(',','')) if m else None,'proc':proc,'hz':hz,'services':svc,'packageNamedWakelocks':locks,'extra':sample_extras(s,p,uid,[i for i,_ in ps])}
class Listener(socketserver.ThreadingTCPServer):
 allow_reuse_address=True;daemon_threads=True
 def __init__(self):
  self.lock=threading.Lock();self.accepts=0;self.inbound=0;self.outbound=0
  super().__init__(('127.0.0.1',48271),Relay)
 def counts(self):
  with self.lock:return [self.accepts,self.inbound,self.outbound]
class Relay(socketserver.BaseRequestHandler):
 def handle(self):
  s=self.server
  with s.lock:s.accepts+=1
  try:
   with socket.create_connection(('127.0.0.1',5557),timeout=2) as dst:
    ends=[self.request,dst]
    while True:
     which,_,_=select.select(ends,[],[],3)
     if not which:return
     for src in which:
      b=src.recv(16384)
      if not b:return
      ends[1-ends.index(src)].sendall(b)
      with s.lock:
       if src is self.request:s.inbound+=len(b)
       else:s.outbound+=len(b)
  except OSError:pass
def wait_until(t):time.sleep(max(0,t-time.monotonic()))
def run_leg(d,v,cycles,full,lab,n,server,pin,media,relay):
 d.mkdir();sh(PH,'am','force-stop',HP);z=adb(PH,'install','-r',lab/'input'/(v+'.apk'),timeout=240)
 assert 'Success' in z,z;assert 'Success' in sh(PH,'pm','clear',HP)
 # Check actual installed APK, not only host input.
 pp=sh(PH,'pm','path',HP);assert pp.startswith('package:') and len(pp.splitlines())==1
 installed=sh(PH,'sha256sum',pp.removeprefix('package:')).split()[0]
 assert hashlib.sha256((lab/'input'/(v+'.apk')).read_bytes()).hexdigest()==installed
 (d/'installed.sha256').write_text(installed)
 if v=='D1':
  h=open_phone();tap(tab(h,'ТВ'))
  def no_device_card():
   t=ui();w=words(t)
   return t if 'Подключите телевизор' in w and 'Первый запуск' in w and HD not in w and NAME not in w else None
  w=retry(no_device_card);capture(d,'no-saved-device',w)
 sh(TV,'am','force-stop',TP);seed();h=open_phone();p=tab(h,'ТВ');home=tab(h,'Дом')
 # Prewarm package, neither discovery nor a pairing click is sent.
 before=relay.counts();tap(p)
 def wait_card():
  t=ui();return t if checked(v,t) else None
 card=retry(wait_card);capture(d,'selected-tv',card)
 if v=='D1':
  vis=words(card)
  if not {'Пульт','Отправить файл','Проверить работу'}<=vis:
   size=re.findall(r'(\d+)x(\d+)',sh(PH,'wm','size'));w,h=map(int,size[-1])
   for _ in range(3):
    sh(PH,'input','swipe',w//2,int(h*.72),w//2,int(h*.4),350);t=ui();vis|=words(t)
    if {'Пульт','Отправить файл','Проверить работу'}<=vis:break
   capture(d,'actions',t);sh(PH,'input','swipe',w//2,int(h*.32),w//2,int(h*.82),300);retry(wait_card)
  assert {'Пульт','Отправить файл','Проверить работу'}<=vis
 tap(home);time.sleep(.4);sh(PH,'dumpsys','gfxinfo',HP,'reset')
 show=[];frames={}
 for j in range(cycles):
  t0=time.monotonic();tap(p);retry(wait_card);show.append((time.monotonic()-t0)*1000)
  tap(home);time.sleep(.4)
  frames.update(frame_rows(sh(PH,'dumpsys','gfxinfo',HP,'framestats')))
 (d/'ui.json').write_text(json.dumps({'ackSemanticsMs':show,'note':'includes uiautomator idle/dump, not physical tap-to-pixel','hwuiMs':list(frames.values()),'sideEffectsEndpointBefore':before,'sideEffectsEndpointAfter':relay.counts()}))
 assert show and frames, 'missing nav samples'
 sh(PH,'input','keyevent','KEYCODE_HOME')
 idle=time.monotonic()
 for sec in ([0,120,600] if full else [0,6]):
  wait_until(idle+sec);addlog(d,{'stage':'after-close','sec':sec,'observer':'background-phone+idle-tv','phone':snap(PH,HP),'tv':snap(TV,TP),'endpoint':relay.counts()})
 # Use existing native reference video fixture. The setup route is local explicit test IPC; not a phone-to-TV handoff proof.
 n.set_preferences(pin);state=n.State(media);server.state=state
 out=sh(TV,'am','start','-W','--user','current','-n',TP+'/.TvPlayback','-a','dev.hck.tv.PLAY_PERSONAL','--es','commandId',n.COMMAND)
 assert 'Error' not in out and 'Exception' not in out,out
 n.wait_for(lambda:state.reported('playing'),'No rendered frame',50)
 with state.lock:
  assert state.ranges and any(r[0]=='playing' and r[3]==360 and r[4]>0 for r in state.reports),state.reports
 start=time.monotonic()
 (d/'first-render.json').write_text(json.dumps({'playingTiming':state.timings,'firstRenderedStage':'MEDIA_INFO_VIDEO_RENDERING_START reported by product','activityAmStart':out}))
 # Card visible during movie; compare THE SAME screens/routes across variants.
 h=open_phone();tap(tab(h,'ТВ'));retry(wait_card)
 for sec in ([0,120,600,900] if full else [0,10]):
  wait_until(start+sec)
  with state.lock:tail=list(state.reports[-2:]);ranges=len(state.ranges)
  addlog(d,{'stage':'movie','sec':sec,'phone':snap(PH,HP),'tv':snap(TV,TP),'endpoint':relay.counts(),'ranges':ranges,'reports':tail})
  assert not state.reported('error') and not state.reported('ended')
 n.signal(state,'e'*32,'pause')
 with state.lock:
  assert any(r[0]=='paused' and r[1]>=(890_000 if full else 6_000) for r in state.reports),state.reports[-5:]
  (d/'film.json').write_text(json.dumps({'ranges':state.ranges,'reports':state.reports,'timings':state.timings}))
 sh(TV,'input','keyevent','4');n.wait_for(lambda:state.reported('ended'),'No clean end',20)
 after=relay.counts();(d/'endpoint.json').write_text(json.dumps({'before':before,'after':after,'delta':[b-a for a,b in zip(before,after)]}))
 if v=='D1' and before!=after:raise AssertionError(('unrequested outbound to saved TV',before,after))
def route_class(output):
 # This is laboratory route classification, not a DNS/provider claim. Never
 # persist raw guest addressing/interface dumps or raw network stderr.
 q=output.lower()
 if any(x in q for x in ('unreachable','no route to host','network is down','not found')):return 'unreachable'
 if re.search(r'\bdev\s+(?:wlan\d+|eth\d+)\b',q):return 'guest-lan-interface'
 if re.search(r'\bdev\s+\S+',q):return 'other-route'
 return 'unknown'
def nc_class(output):
 q=output.lower()
 if 'refused' in q:return 'connection-refused'
 if 'unreachable' in q or 'no route' in q:return 'network-unreachable'
 if 'timed out' in q or 'timeout' in q:return 'timeout'
 if 'usage:' in q or 'unknown option' in q or 'bad option' in q:return 'command-rejected'
 return 'other-or-empty'
def calibrate_relay(out,relay):
 path=out/'relay-control.json'
 data={'target':'saved-emulator-only:48271 -> tv-avd:5557','scope':'counts connections/bytes on selected fixture endpoint; not all system traffic',
       'attempts':[],'status':'not-calibrated'}
 def save():path.write_text(json.dumps(data,indent=2))
 try:
  before=relay.counts()
  data['hostBefore']=before
  # Prove listener availability from its own namespace. This increment is
  # excluded from guest calibration and every subsequent measured leg.
  with socket.create_connection(('127.0.0.1',48271),timeout=2) as probe:probe.shutdown(socket.SHUT_WR)
  retry(lambda:relay.counts()[0]>before[0],5)
  after=relay.counts();data['hostAfter']=after
  assert after[0]==before[0]+1, 'unexpected additional relay connections before phone probe'
  save()
  for i in range(1,4):
   row={'attempt':i,'before':relay.counts(),'route':'unknown','ncExit':None,'ncClass':'unknown'}
   data['attempts'].append(row)
   try:row['route']=route_class(sh(PH,'ip route get 10.0.2.2 2>&1; exit 0',timeout=6))
   except (RuntimeError,subprocess.TimeoutExpired):row['route']='adb-route-unavailable'
   try:
    # sleep keeps stdin open briefly without sending any payload. A bare
    # /dev/null can terminate nc before a connection is fully observed.
    # Preserve the actual nc status (including error) and classify its
    # diagnostics; never discard an unsuccessful calibration or use a
    # different guest address/port to pass the same gate.
    result=sh(PH,"sleep 1 | toybox nc -w 2 10.0.2.2 48271 2>&1 >/dev/null; rc=$?; printf '\\nCONTROL_RC=%d\\n' \"$rc\"",timeout=10)
    m=re.search(r'(?:^|\n)CONTROL_RC=(\d+)$',result)
    row['ncExit']=int(m[1]) if m else None
    row['ncClass']=nc_class(result)
   except subprocess.TimeoutExpired:row['ncClass']='adb-command-timeout'
   except RuntimeError:row['ncClass']='adb-command-error'
   try:retry(lambda:relay.counts()[0]>row['before'][0],5)
   except AssertionError:pass
   row['after']=relay.counts();save()
   if row['after'][0]>row['before'][0]:
    # Only a NEW accept during the explicit PHONE probe counts. A prior
    # loopback listener self-test must never satisfy this condition.
    data['positive']=[v-u for u,v in zip(after,row['after'])]
    data['postCalibrationBaseline']=row['after']
    data['status']='phone-accepted'
    return
  raise AssertionError('No phone TCP accept after three bounded pre-app probes; no measurements')
 finally:save()
def initialize_device(s,out):
 # All fields allowlisted; record each serial's actual root capability before
 # product setup so failure cannot conceal which emulator failed.
 assert sh(s,'getprop','ro.kernel.qemu')=='1' and sh(s,'getprop','ro.build.version.sdk')=='34'
 path=out/('phone-observer.json' if s==PH else 'tv-observer.json')
 info={'serial':s,'buildType':sh(s,'getprop','ro.build.type'),'initialUid':sh(s,'id','-u'),'rootRequested':False}
 path.write_text(json.dumps(info))
 if s==PH and info['initialUid']!='0':
  assert info['buildType'] in ('userdebug','eng'),('phone fixture requires userdebug/eng',info)
  info['rootRequested']=True
  try:
   response=adb(s,'root',timeout=15)
   info['rootResponse']='refused' if 'cannot run as root' in response.lower() else 'requested'
   path.write_text(json.dumps(info))
   assert info['rootResponse']!='refused',('phone adbd refused root',info)
   # wait-for-device alone can return while the old adbd transport is still
   # present. Await actual root UID on the same emulator after asynchronous restart.
   retry(lambda:sh(s,'id','-u',timeout=4)=='0',sec=20)
  finally:path.write_text(json.dumps(info))
 info['finalUid']=sh(s,'id','-u');path.write_text(json.dumps(info))
 if s==PH:assert info['finalUid']=='0',('phone fixture requires confirmed root',info)
 # No root request on TV. Binding is via the debug application's own run-as.
 sh(s,'input','keyevent','KEYCODE_WAKEUP');sh(s,'wm','dismiss-keyguard');sh(s,'settings','put','system','screen_off_timeout','1800000')
def main():
 lab=Path(os.environ['LAB']);out=Path(os.environ['OUT']);full=os.environ['LAB_PHASE']=='full'
 assert sorted(re.findall(r'^(emulator-\d+)\s+device',subprocess.check_output(['adb','devices']).decode(),re.M))==[PH,TV]
 for s in (PH,TV):initialize_device(s,out)
 info={s:{k:sh(s,'getprop',k) for k in ('ro.product.cpu.abilist','ro.build.fingerprint','ro.build.version.sdk','ro.dalvik.vm.native.bridge')} for s in (PH,TV)}
 (out/'devices.json').write_text(json.dumps(info,indent=2)); assert 'arm64-v8a' in info[PH]['ro.product.cpu.abilist']
 assert 'Success' in adb(TV,'install','-r',lab/'input/TV.apk',timeout=150)
 nfile=lab/'U/test/tv-native-playback-emulator.py';spec=importlib.util.spec_from_file_location('fixture',nfile);n=importlib.util.module_from_spec(spec);spec.loader.exec_module(n)
 n.adb=lambda *a,timeout=30,input=None:adb(TV,*a,data=input,timeout=timeout)
 media=(lab/'fixed.mp4').read_bytes()
 key=lab/'ephemeral.key';cert=lab/'ephemeral.crt'
 subprocess.run(['openssl','req','-x509','-newkey','rsa:2048','-nodes','-days','1','-subj','/CN=NODE01-lab-fixture','-keyout',key,'-out',cert],check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
 pin=hashlib.sha256(ssl.PEM_cert_to_DER_cert(cert.read_text())).hexdigest()
 ctx=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER);ctx.load_cert_chain(cert,key)
 with http.server.ThreadingHTTPServer(('127.0.0.1',18761),n.Handler) as server,Listener() as relay:
  server.socket=ctx.wrap_socket(server.socket,server_side=True)
  for service in (server,relay):threading.Thread(target=service.serve_forever,daemon=True).start()
  adb(TV,'reverse','tcp:18761','tcp:18761')
  try:
   # Positive control identifies the observed endpoint BEFORE app execution.
   calibrate_relay(out,relay)
   for i,order in enumerate([('U','D0','D1'),('D0','D1','U'),('D1','U','D0')] if full else [('U','D0','D1')]):
    for v in order:run_leg(out/(str(i+1)+'-'+v),v,[17,17,16][i] if full else 2,full,lab,n,server,pin,media,relay)
  finally:
   adb(TV,'reverse','--remove','tcp:18761');server.shutdown();relay.shutdown()
if __name__=='__main__':main()
