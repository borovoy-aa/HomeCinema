"""One disposable Android phone AVD only; real, unchanged ARM64 APK."""
import json,os,re,subprocess,sys,time,xml.etree.ElementTree as ET
from pathlib import Path
out=Path(sys.argv[1]).resolve();apk=Path(sys.argv[2]).resolve()
PKG='dev.hck.homecinema';state={'apkSha256':sys.argv[3],'sourceSha':sys.argv[4],'scope':'offline translated ABI Android emulator only'}
def cmd(*args,check=True):
 r=subprocess.run(['adb',*args],capture_output=True,timeout=60)
 if check and r.returncode:raise RuntimeError((args,r.stdout.decode(errors='replace'),r.stderr.decode(errors='replace')))
 return r.stdout.decode(errors='replace')+r.stderr.decode(errors='replace')
def save():
 (out/'assessment.json').write_text(json.dumps(state,indent=2)+'\n')
serial=cmd('get-serialno').strip()
assert re.fullmatch(r'emulator-\d+',serial) and cmd('shell','getprop','ro.kernel.qemu').strip()=='1'
for prop in ['ro.product.cpu.abilist','ro.product.cpu.abilist64','ro.dalvik.vm.native.bridge','ro.build.version.sdk','ro.build.fingerprint','ro.product.model']:
 state[prop]=cmd('shell','getprop',prop).strip()
state['memory']=cmd('shell','head','-1','/proc/meminfo').strip()
(out/'android-abi.txt').write_text(cmd('shell','getprop','ro.product.cpu.abilist')+cmd('shell','getprop','ro.dalvik.vm.native.bridge'))
save()
install=cmd('install','--no-streaming',str(apk),check=False);(out/'install.txt').write_text(install)
if 'Success' not in install:
 state['blocked']='exact ARM64 APK did not install';state['install']=install;save();raise SystemExit(0)
cmd('shell','am','force-stop',PKG)
start=cmd('shell','am','start','-W','-n',PKG+'/.MainActivity',check=False)
(out/'cold-start-am.txt').write_text(start)
def screenshot(name):
 s=subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True,check=True,timeout=30);(out/(name+'.png')).write_bytes(s.stdout)
def xml(name):
 remote='/data/local/tmp/node01-phone-ui.xml'
 cmd('shell','rm','-f',remote)
 cmd('shell','uiautomator','dump',remote)
 data=cmd('shell','cat',remote);(out/(name+'.xml')).write_text(data)
 return ET.fromstring(data[data.find('<?xml'):])
def tap(node):
 pts=list(map(int,re.findall(r'\d+',node.get('bounds',''))));assert len(pts)==4
 cmd('shell','input','tap',str((pts[0]+pts[2])//2),str((pts[1]+pts[3])//2))
def find(tree,needle):
 matches=[x for x in tree.iter('node') if any(needle==x.get(k,'').strip() for k in ('text','content-desc'))]
 return matches[0] if len(matches)==1 else None
def snap(label):
 pids=cmd('shell','pidof',PKG,check=False).strip()
 info={'pids':pids,'activity':cmd('shell','dumpsys','activity','activities'),'service':cmd('shell','dumpsys','activity','services',PKG),
       'meminfo':cmd('shell','dumpsys','meminfo',PKG,check=False),'cpuinfo':cmd('shell','dumpsys','cpuinfo'),'power':cmd('shell','dumpsys','power'),
       'gfxinfo':cmd('shell','dumpsys','gfxinfo',PKG,'framestats',check=False),'processes':cmd('shell','ps','-A','-o','USER,PID,PPID,RSS,NAME',check=False)}
 if pids:
  for pid in pids.split():
   if pid.isdigit():
    # Shell may be denied app-private proc entries. Preserve the exact restriction.
    for k,args in [('stat',('cat',f'/proc/{pid}/stat')),('status',('cat',f'/proc/{pid}/status')),('fds',('ls','-la',f'/proc/{pid}/fd'))]:
     info[pid+'-'+k]=cmd('shell',*args,check=False)
 (out/(label+'.json')).write_text(json.dumps(info))
def stop():
 cmd('shell','input','keyevent','KEYCODE_WAKEUP',check=False)
 cmd('shell','am','force-stop',PKG,check=False)
try:
 time.sleep(12);screenshot('first-launch');snap('foreground')
 tree=xml('first-launch')
 own=[n for n in tree.iter('node') if n.get('package')==PKG]
 if not own or 'Status: ok' not in start:
  state['blocked']='APK installed, but first activity/accessible phone screen not proved';save();raise SystemExit(0)
 state['ui']='rendered accessible package subtree';save()
 n=find(tree,'Запустить сервер')
 if n is None:
  state['fgs']='not attempted: exact start action not in initial accessible tree'
 else:
  tap(n);time.sleep(4)
  t=xml('permission')
  # Only the local, standard Android notification prompt; no credentials.
  for a in t.iter('node'):
   if a.get('package') in ('com.google.android.permissioncontroller','com.android.permissioncontroller') and a.get('resource-id','').endswith(':id/permission_allow_button'):
    tap(a);break
  time.sleep(15);snap('fgs-screen-on');screenshot('fgs-screen-on')
  service=json.loads((out/'fgs-screen-on.json').read_text())['service']
  state['fgs']='confirmed foreground notification service' if 'isForeground=true' in service and PKG+'/.Hub' in service else 'not proved'
  cmd('shell','input','keyevent','KEYCODE_SLEEP')
  time.sleep(15);snap('screen-off-start');time.sleep(20);snap('screen-off-end')
  state['screenOff']='samples captured; verify actual DISPLAY state in power dump'
  cmd('shell','input','keyevent','KEYCODE_WAKEUP')
  cmd('shell','wm','dismiss-keyguard',check=False)
  time.sleep(3);snap('resume');screenshot('resume')
 save()
finally:
 (out/'logcat.txt').write_text(cmd('logcat','-d','-s','AndroidRuntime','flutter','ActivityManager','Displayed',check=False))
 stop()
