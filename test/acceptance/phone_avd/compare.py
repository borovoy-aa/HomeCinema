"""Exact A/B/C APKs on one disposable, isolated Android phone AVD.
Cold = process force-stop (not cold device or kernel page cache), warm = same PID.
No product instrumentation, no user credentials, no physical hardware claims.
"""
import json,math,re,statistics,subprocess,time,sys,xml.etree.ElementTree as ET,hashlib
from collections import Counter
from pathlib import Path
D=Path(sys.argv[1]).resolve(); manifest=json.loads((D/'manifest.json').read_text())
PKG='dev.hck.homecinema'
def adb(*args,check=True,timeout=60):
 r=subprocess.run(['adb',*args],capture_output=True,timeout=timeout)
 msg=(r.stdout+r.stderr).decode(errors='replace')
 if check and r.returncode:raise RuntimeError((args,msg))
 return msg.strip()
assert re.fullmatch(r'emulator-\d+',adb('get-serialno'))
assert adb('shell','getprop','ro.kernel.qemu')=='1'
abi=adb('shell','getprop','ro.product.cpu.abilist');assert 'arm64-v8a'in abi
info={'abi':abi,'bridge':adb('shell','getprop','ro.dalvik.vm.native.bridge'),'sdk':adb('shell','getprop','ro.build.version.sdk'),'fingerprint':adb('shell','getprop','ro.build.fingerprint'),'memory':adb('shell','head','-1','/proc/meminfo')}
(D/'avd.json').write_text(json.dumps(info,indent=2))
def save_json(p,obj):p.write_text(json.dumps(obj,ensure_ascii=False,indent=2)+'\n')
def pid():return adb('shell','pidof',PKG,check=False)
def require_pid():
 p=pid();assert re.fullmatch(r'[1-9]\d*',p),p;return p
def action_start():
 return adb('shell','am','start','-W','-n',PKG+'/.MainActivity',timeout=90)
def png(path):
 p=subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True,check=True,timeout=30);path.write_bytes(p.stdout)
def tree(path):
 remote='/data/local/tmp/node01-phone-bench.xml'
 adb('shell','rm','-f',remote);adb('shell','uiautomator','dump',remote,timeout=45)
 data=adb('shell','cat',remote);xml=ET.fromstring(data[data.find('<?xml'):]);path.write_text(data)
 return xml
def click(t,needle,prefix=False):
 found=[]
 for n in t.iter('node'):
  if n.get('package')!=PKG:continue
  labels=[n.get(k,'').strip()for k in ('content-desc','text')]
  if any((x.startswith(needle) if prefix else x==needle) for x in labels):found.append(n)
 if len(found)!=1:return False
 pts=list(map(int,re.findall(r'\d+',found[0].get('bounds',''))))
 assert len(pts)==4
 adb('shell','input','tap',str((pts[0]+pts[2])//2),str((pts[1]+pts[3])//2));time.sleep(3)
 return True
def snapshot(d,label):
 start=time.monotonic();p=pid();row={'label':label,'mono':start,'pid':p,'meminfo':adb('shell','dumpsys','meminfo',PKG,check=False),'cpuinfo':adb('shell','dumpsys','cpuinfo'),'power':adb('shell','dumpsys','power'),'service':adb('shell','dumpsys','activity','services',PKG),'processes':adb('shell','ps','-A','-o','USER,PID,PPID,RSS,NAME',check=False)}
 for app_pid in p.split():
  if app_pid.isdigit():
   for name,args in [('stat',('cat',f'/proc/{app_pid}/stat')),('status',('cat',f'/proc/{app_pid}/status')),('fds',('ls',f'/proc/{app_pid}/fd'))]:
    row[app_pid+'-'+name]=adb('shell',*args,check=False)
 # Exact release app may reject run-as. Record any restriction, not zero bytes.
 if adb('shell','id','-u')=='0':
  journal='/data/user/0/'+PKG+'/files/node01-diagnostics/'
  data=adb('shell','cat',journal+'events.old.tsv',journal+'events.tsv',check=False)
  counts=Counter()
  for line in data.splitlines():
   fields=line.split('\t')
   if len(fields)==6 and re.fullmatch(r'[0-9]+',fields[0]) and re.fullmatch(r'[a-z0-9_.]+',fields[2]):counts[fields[2]]+=1
  row['journal']={'entries':dict(counts),'sizes':adb('shell','du','-a',journal,check=False),'scope':'bounded journal tail, may rotate/drop; not all RPCs are logged'}
 else:row['journal']=adb('shell','run-as',PKG,'du','-a','files/node01-diagnostics',check=False)
 with (d/'resources.jsonl').open('a') as f:f.write(json.dumps(row)+'\n')
 return row
def pack_sample(d,label,n=4,spacing=10):
 for i in range(n):
  snapshot(d,f'{label}-{i}');time.sleep(spacing)
def check_launch(text,kind):
 assert 'Status: ok'in text and 'Activity: '+PKG+'/.MainActivity'in text,text
 # Existing-task hot returns no TotalTime on API34. WaitTime is the
 # same Android am -W command completion metric on every warm sample.
 metric='TotalTime' if kind=='cold' else 'WaitTime'
 m=re.search(r'^'+metric+r': (\d+)$',text,re.M)
 assert m,text
 mode=re.search(r'^LaunchState: (.+)$',text,re.M)
 if kind=='cold':assert mode and mode[1]=='COLD',text
 # Warm same PID + foreground task identity are checked separately.
 return {'ms':int(m[1]),'metric':metric,'launchState':mode[1] if mode else 'unreported','raw':text}
def summary(v):
 t=sorted(v);assert len(t)==30
 def q(p):return t[math.ceil(len(t)*p)-1]
 return {'n':len(t),'p50Ms':q(.5),'p95Ms':q(.95),'p99Ms':q(.99),'maxMs':t[-1],'minMs':t[0],'sdMs':statistics.pstdev(t)}
records={k:{'cold':[],'warm':[]} for k in 'ABC'}
for serial,k in enumerate('ABCCBA',1):
    out=D/(str(serial)+k);out.mkdir(exist_ok=False)
    apk=D/(k+'.apk')
    assert hashlib.sha256(apk.read_bytes()).hexdigest()==manifest[k]['apkSha256']
    adb('unroot',check=False);adb('wait-for-device')
    assert adb('shell','id','-u')!='0','launch timing must run normal shell'
    adb('shell','input','keyevent','KEYCODE_WAKEUP');adb('shell','wm','dismiss-keyguard',check=False)
    adb('uninstall',PKG,check=False)
    instal=adb('install','--no-streaming',str(apk),timeout=90);assert 'Success'in instal,instal
    # Unmeasured first install/setup. Privilege flow untouched.
    first=action_start();check_launch(first,'cold')
    time.sleep(8);png(out/'first.png');t=tree(out/'first.xml')
    assert any(x.get('package')==PKG for x in t.iter('node'))
    save_json(out/'first-start.json',first)
    for i in range(15):
       adb('shell','am','force-stop',PKG);assert not pid(),pid()
       c=check_launch(action_start(),'cold');p=require_pid();records[k]['cold'].append(c['ms'])
       time.sleep(1)
       adb('shell','input','keyevent','KEYCODE_HOME');time.sleep(1)
       w=check_launch(action_start(),'warm');assert require_pid()==p
       resumed=adb('shell','dumpsys','activity','activities')
       assert any(PKG in line for line in resumed.splitlines() if 'topResumedActivity' in line or 'mResumedActivity' in line), 'warm task not confirmed resumed'
       records[k]['warm'].append(w['ms'])
       with (out/'launches.jsonl').open('a') as f:f.write(json.dumps({'seq':i+1,'pid':p,'cold':c,'warm':w})+'\n')
    # Only after timing. Official userdebug AVD read-only app/proc inspection.
    response=adb('root',check=False);adb('wait-for-device')
    root_status={'command':response,'uid':adb('shell','id','-u')}
    save_json(out/'observer-privilege.json',root_status)
    time.sleep(5);t=tree(out/'home.xml');png(out/'home.png')
    pack_sample(out,'idle-home',3,6)
    fg='not-attempted'
    # Observed in real B smoke: exact semantic monitor entry from main screen.
    if click(t,'Открыть монитор станции.',prefix=True):
       tm=tree(out/'monitor.xml');png(out/'monitor.png');pack_sample(out,'monitor',3,6)
       if click(tm,'К запуску сервера'):
          tm=tree(out/'server.xml');png(out/'server.png')
       if click(tm,'Запустить сервер'):
          tperm=tree(out/'permission.xml')
          for n in tperm.iter('node'):
           if n.get('package') in ('com.android.permissioncontroller','com.google.android.permissioncontroller') and n.get('resource-id','').endswith(':id/permission_allow_button'):
            pts=list(map(int,re.findall(r'\d+',n['bounds'] if isinstance(n,dict) else n.get('bounds',''))));adb('shell','input','tap',str((pts[0]+pts[2])//2),str((pts[1]+pts[3])//2));break
          time.sleep(12)
          row=snapshot(out,'server-started')
          fg='observed-FGS' if 'isForeground=true' in row['service'] and PKG+'/.Hub' in row['service'] else 'requested-but-FGS-unconfirmed'
          png(out/'server-started.png')
          if fg=='observed-FGS':
           pack_sample(out,'fgs-screen-on',3,6)
           adb('shell','input','keyevent','KEYCODE_SLEEP');time.sleep(5)
           pack_sample(out,'fgs-screen-off',4,6)
           adb('shell','input','keyevent','KEYCODE_WAKEUP');adb('shell','wm','dismiss-keyguard',check=False);time.sleep(3);snapshot(out,'fgs-resume')
    save_json(out/'verdict.json',{'foregroundService':fg,'offline':True,'translatedABI':True,'launches':15})
    (out/'gfxinfo.txt').write_text(adb('shell','dumpsys','gfxinfo',PKG,'framestats',check=False))
    (out/'logcat.txt').write_text(adb('logcat','-d','-s','AndroidRuntime','flutter','ActivityManager',check=False))
    adb('shell','am','force-stop',PKG);adb('uninstall',PKG)
    adb('unroot',check=False);adb('wait-for-device')
save_json(D/'summary.json',{'coldWarm':{k:{kind:summary(v) for kind,v in d.items()} for k,d in records.items()},'order':'ABCCBA','semantics':'cold am -W TotalTime (process, not cold device); warm am -W WaitTime (same PID and confirmed resumed task, not first-frame time); n=30 each empirical p99 descriptive; offline only'})
