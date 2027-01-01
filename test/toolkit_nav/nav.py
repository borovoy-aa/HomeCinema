"""Navigation only, no product patch; calibration and isolated AVD setup from the immutable long controller."""
import sys,os,json,hashlib,time,threading,re
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'toolkit_card'))
import measure as m
from analyze import BLOCKS,N

def selected(root,title):
 return any(title in m.tokens(n) and n.get('selected')=='true' for n in root.iter())
def rows(t):
 allrows={}
 for section in t.split('---PROFILEDATA---')[1::2]:
  lines=section.strip().splitlines()
  if not lines: continue
  h=lines[0].strip().strip(',').split(',')
  for line in lines[1:]:
   try:
    v={k:int(w) for k,w in zip(h,line.strip().strip(',').split(','))}
    i,e=v['IntendedVsync'],v['FrameCompleted']
    if v['Flags']==0 and 0<i<e and e-i<60_000_000_000: allrows[i,e]=v
   except (KeyError,ValueError): pass
 return allrows

def leg(out,idx,variant,lab,relay):
 d=out/f'{idx:02}-{variant}';d.mkdir()
 a=lab/'input'/f'{variant}.apk'
 m.sh(m.PH,'am','force-stop',m.HP)
 assert 'Success' in m.adb(m.PH,'install','-r',a,timeout=180) and 'Success' in m.sh(m.PH,'pm','clear',m.HP)
 path=m.sh(m.PH,'pm','path',m.HP);assert path.startswith('package:') and '\n' not in path
 sha=m.sh(m.PH,'sha256sum',path[8:]).split()[0];assert sha==hashlib.sha256(a.read_bytes()).hexdigest()
 (d/'installed.sha256').write_text(sha)
 m.seed();root=m.open_phone();coords={s:m.tab(root,s) for s in ('ТВ','Дом')}
 def assert_view(s):
  def ok():
   u=m.ui();return selected(u,s) and (s!='ТВ' or m.checked(variant,u))
  assert m.retry(ok,15)
 for _ in range(3):
  for s in ('ТВ','Дом'):m.tap(coords[s]);assert_view(s)
 # Timestamp window: guest BOOTTIME (/proc/uptime, 10ms quantization). UIA outside.
 config=b'buffers { size_kb: 32768 fill_policy: DISCARD } data_sources { config { name: "android.surfaceflinger.frametimeline" } } data_sources { config { name: "linux.process_stats" process_stats_config { scan_all_processes_on_start: true } } } duration_ms: 900000\n'
 remote='/data/local/tmp/nav-perfetto.pb';m.adb(m.PH,'shell','-T','cat > /data/local/tmp/nav.pbtxt',data=config)
 raw=m.sh(m.PH,'perfetto','--background-wait','--txt','-c','/data/local/tmp/nav.pbtxt','-o',remote)
 ids=re.findall(r'^\s*(\d+)\s*$',raw,re.M);pid=ids[-1] if ids else m.sh(m.PH,'pidof','perfetto')
 assert pid.isdigit() and int(pid)>1,(raw,pid)
 (d/'phone.pid').write_text(m.sh(m.PH,'pidof',m.HP));before=relay.counts()
 try:
  with (d/'directions.jsonl').open('w') as log:
   for cycle in range(N):
    for direction,title in [('open','ТВ'),('close','Дом')]:
     m.sh(m.PH,'dumpsys','gfxinfo',m.HP,'reset')
     x,y=coords[title]; stamp=m.sh(m.PH,f'cat /proc/uptime; input tap {x} {y}; sleep 0.65; cat /proc/uptime').splitlines()
     assert len(stamp)==2
     start,end=[round(float(t.split()[0])*1e9) for t in stamp];assert 0<start<end
     rawgfx=m.sh(m.PH,'dumpsys','gfxinfo',m.HP,'framestats');g=list(rows(rawgfx).values())
     t=time.monotonic();assert_view(title);confirm=time.monotonic()-t
     print(json.dumps(dict(cycle=cycle,direction=direction,startBootNs=start,endBootNs=end,uiVerifyAfterWindowMs=round(confirm*1000,3),gfx=g)),file=log,flush=True)
 finally:
  m.sh(m.PH,'kill','-INT',pid)
  m.retry(lambda: m.sh(m.PH,'test ! -d /proc/'+pid+' && echo done || true')=='done',30)
  m.adb(m.PH,'pull',remote,d/'trace.pb',timeout=60)
 assert relay.counts()==before
 (d/'endpoint.json').write_text(json.dumps({'before':before,'after':relay.counts()}))
def main():
 lab,out=Path(os.environ['LAB']),Path(os.environ['OUT'])
 for s in (m.PH,m.TV):m.initialize_device(s,out)
 assert 'Success' in m.adb(m.TV,'install','-r',lab/'input/TV.apk',timeout=160)
 with m.Listener() as relay:
  threading.Thread(target=relay.serve_forever,daemon=True).start()
  try:
   m.calibrate_relay(out,relay)
   for i,v in enumerate(BLOCKS,1):leg(out,i,v,lab,relay)
  finally:relay.shutdown()
if __name__=='__main__':main()
