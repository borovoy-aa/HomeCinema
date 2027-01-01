import csv,io,json,sys,subprocess,math,random
from pathlib import Path
# Predeclared adjacent blocks: control D0-D0, U-D0, D0-U, D0-D1, D1-D0.
BLOCKS=('D0','D0','U','D0','D0','U','D0','D1','D1','D0')
N=50
def describe(v):
 if not v:raise ValueError('empty cohort')
 v=sorted(v);p=lambda x:v[math.ceil(len(v)*x)-1];return dict(n=len(v),p50=p(.5),p95=p(.95) if len(v)>=20 else None,p99=p(.99) if len(v)>=100 else None,max=max(v),heavyPP=100*sum(x>32 for x in v)/len(v))
def effect(a,b):
 return b['p95']/a['p95'],b['heavyPP']-a['heavyPP']
def ci(a,b):
 rng=random.Random(20270102);x=[];y=[]
 for _ in range(1000):
  sample=lambda v:describe([n for row in rng.choices(v,k=len(v)) for n in row])
  c,d=sample(a),sample(b)
  if c['p95'] and d['p95']:
   u,v=effect(c,d);x.append(u);y.append(v)
 if len(x)!=1000: return None
 return [[sorted(v)[24],sorted(v)[974]] for v in [x,y]]
def verdict(control, pairs):
 if not control or not (.95<=control[0]<=1.05 and abs(control[1])<=1):return 'INCONCLUSIVE_CONTROL'
 if not all(p and p['intervals'] for p in pairs):return 'INCONCLUSIVE_COVERAGE'
 if all(p['intervals'][0][1]<=1.05 and p['intervals'][1][1]<=1 for p in pairs):return 'WITHIN_NAV_BUDGETS'
 if all(p['intervals'][0][0]>1.05 for p in pairs) or all(p['intervals'][1][0]>1 for p in pairs):return 'REPEATED_WORSENING'
 return 'INCONCLUSIVE'
def main(o,tp):
 stats={};groups={};loss=False
 for i,v in enumerate(BLOCKS,1):
  k=f'{i:02}-{v}';d=o/k;pid=int((d/'phone.pid').read_text())
  assert pid>1
  query=lambda sql:subprocess.run([str(tp),'-Q',sql,str(d/'trace.pb')],capture_output=True,text=True,check=True,timeout=90).stdout
  losses=query("select name,value from stats where value>0 and (severity='data_loss' or severity='error')");(d/'trace-loss.csv').write_text(losses)
  if list(csv.DictReader(io.StringIO(losses))):loss=True
  table=query(f"SELECT ts,dur,surface_frame_token,display_frame_token,jank_type,layer_name,p.pid FROM actual_frame_timeline_slice f JOIN process p USING(upid) WHERE p.pid={pid} AND dur>0 ORDER BY ts")
  (d/'frames.csv').write_text(table);frames=list(csv.DictReader(io.StringIO(table)));assert frames,'missing target-PID FrameTimeline'
  rows=[json.loads(s) for s in (d/'directions.jsonl').read_text().splitlines()];assert [(r['cycle'],r['direction']) for r in rows]==[(c,q) for c in range(N) for q in ('open','close')]
  stats[k]={};groups[k]={}
  for q in ('open','close'):
   cohort=[r for r in rows if r['direction']==q];result={}
   for source in ('hwui','timeline'):
    samples=[]
    for r in cohort:
     a,b=r['startBootNs'],r['endBootNs'];assert a<b
     if source=='hwui': l=[(g['FrameCompleted']-g['IntendedVsync'])/1e6 for g in r['gfx'] if a<=g['IntendedVsync']<=b]
     else:
      # Do not mix layers by counting them as independent UI frames: group
      # layer events by app surface token, report max slice duration per token.
      spans={}
      for t in frames:
       if a<=int(t['ts'])<=b and t['surface_frame_token'].isdigit() and int(t['surface_frame_token'])>0:
        tok=t['surface_frame_token'];spans[tok]=max(spans.get(tok,0),int(t['dur'])/1e6)
      l=list(spans.values())
     samples.append(l)
    flat=[x for l in samples for x in l];count=sum(bool(l) for l in samples)
    result[source]=dict(representedActions=count,cycles=N,summary=describe(flat) if flat else None);groups[k][q+source]=samples
   stats[k][q]=result
 out={}
 for q in ('open','close'):
  for source in ('hwui','timeline'):
   metric=q+source;arms=list(groups);deficient=any(stats[k][q][source]['representedActions']<.9*N or not stats[k][q][source]['summary'] or not stats[k][q][source]['summary']['p95'] for k in arms)
   def compare(i,j):
    a,b=arms[i],arms[j];ac,bc=stats[a][q][source]['summary'],stats[b][q][source]['summary']
    if not ac or not bc or not ac['p95'] or not bc['p95']:return None
    return dict(arms=[a,b],effect=effect(ac,bc),intervals=ci(groups[a][metric],groups[b][metric]))
   control=compare(0,1);pairs=[[compare(2,3),compare(5,4)],[compare(6,7),compare(9,8)]]
   out[metric]=dict(control=control,pairs=pairs,decisions=[('INCONCLUSIVE_COVERAGE' if deficient or loss else verdict(control['effect'] if control else None,ps)) for ps in pairs])
 report=dict(blocks=stats,effects=out,traceLossDetected=loss,limits='Isolated phone, guest boot timestamps quantized to 10ms, UIA after each measurement, ADB and warm navigation only. 50 cycles/block, cluster intervals within blocks; no physical input or cold-start claim. No reruns.')
 (o/'nav-results.json').write_text(json.dumps(report,indent=2));print(json.dumps({k:v['decisions'] for k,v in out.items()}))
 if loss or any(any(s.startswith('INCONCLUSIVE_COVERAGE') for s in v['decisions']) for v in out.values()):raise SystemExit('missing coverage/loss; evidence retained, no noninferiority claim')
if __name__=='__main__':
 if sys.argv[1:] == ['--selftest']:
  assert len(BLOCKS)==10 and N==50 and describe([30]*50)['p99'] is None
  assert verdict([1.1,0],[])=='INCONCLUSIVE_CONTROL' and verdict([1,0],[None,None])=='INCONCLUSIVE_COVERAGE'
  assert verdict([1,0],[{'intervals':[[1,1.02],[0,.5]]}]*2)=='WITHIN_NAV_BUDGETS'
  assert verdict([1,0],[{'intervals':[[1.06,1.10],[0,2]]}]*2)=='REPEATED_WORSENING'
 else:main(Path(sys.argv[1]),Path(sys.argv[2]))
