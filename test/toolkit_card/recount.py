#!/usr/bin/env python3
"""Read recorded samples. A smoke compares the paths, NOT the numerical budgets."""
import json, math, os, statistics as stats, sys
from pathlib import Path
out=Path(sys.argv[1])
def pct(xx):
 x=sorted(xx); q=lambda n:x[max(0,math.ceil(n*len(x))-1)]
 return {'n':len(x),'min':min(x),'p50':q(.5),'p95':q(.95) if len(x)>=20 else None,'p99':q(.99) if len(x)>=100 else None,'max':max(x)} if x else {'n':0}
def active_cpu(a,b):
 if not a.get('hz') or a['hz']!=b['hz'] or b['t']<=a['t'] or not a['proc'] or a['proc'].keys()!=b['proc'].keys():return None
 ticks=0
 for n,x in a['proc'].items():
  y=b['proc'][n]
  if x.get('birth') is None or x['birth']!=y.get('birth') or x['pid']!=y.get('pid') or x.get('ticks') is None or y.get('ticks') is None or x['ticks']>y['ticks']:return None
  ticks+=y['ticks']-x['ticks']
 return 100*ticks/((b['t']-a['t'])*a['hz'])
def summarize(leg):
 ui=json.loads((leg/'ui.json').read_text());ev=[json.loads(l) for l in (leg/'events.jsonl').read_text().splitlines()]
 idle={x['sec']:x for x in ev if x['stage']=='after-close'}; movie=[x for x in ev if x['stage']=='movie']
 missing=[]
 for phase,rows in [('idle',list(idle.values())),('active',movie)]:
  for event in rows:
   for p in ('phone','tv'):
    q=event[p];stamp=phase+':'+str(event['sec'])+':'+p
    if q['ownedPackageProcessPssKiB'] is None:missing.append(stamp+':PSS')
    if phase=='active' and (not q['proc'] or q['hz'] is None):missing.append(stamp+':CPU')
    for proc in q['proc'].values():
     for k in ('birth','ticks','threads','fd','rssKiB'):
      if proc.get(k) is None:missing.append(stamp+':'+k)
 for p in ('phone','tv'):
  if active_cpu(movie[0][p],movie[-1][p]) is None:missing.append('active:'+p+':CPUinterval')
 return {'requiredMetricsMissing':missing,'cycles':len(ui['ackSemanticsMs']),'semanticsMs':pct(ui['ackSemanticsMs']),'hwuiMs':pct(ui['hwuiMs']),
         'heavyFramePercent_gt32ms_notJank':100*sum(x>32 for x in ui['hwuiMs'])/len(ui['hwuiMs']),
         'idlePssKiB':{str(t):{p:r[p]['ownedPackageProcessPssKiB'] for p in ('phone','tv')} for t,r in idle.items()},
         'activePssKiB_maxSampled':{p:None if any(x[p]['ownedPackageProcessPssKiB'] is None for x in movie) else max(x[p]['ownedPackageProcessPssKiB'] for x in movie) for p in ('phone','tv')},
         'activeAvgCPU_oneCorePercent':{p:active_cpu(movie[0][p],movie[-1][p]) for p in ('phone','tv')},
         'activeSeconds':movie[-1]['sec'],'savedTvEndpoint':json.loads((leg/'endpoint.json').read_text())['delta']}
res={leg.name:summarize(leg) for leg in sorted(out.glob('[123]-*')) if (leg/'endpoint.json').is_file()}
if not all('1-'+x in res for x in ('U','D0','D1')):raise SystemExit('Not all three arms completed')
out.joinpath('comparison.json').write_text(json.dumps({'arms':res,'physical':False,'scope':'selected saved TV; app-owned processes only; booted offline emulators; no claim of provider/physical latency','gates':'Separate physical and active-phone-server evaluation. A short smoke or unavailable/missing counters are not evidence that the full budgets pass.'},indent=2))

pairs={}
for left,right in [('U','D0'),('D0','D1')]:
 details=[]
 for number in range(1,4):
  lk=f'{number}-{left}';rk=f'{number}-{right}'
  if lk not in res or rk not in res:continue
  l,r=res[lk],res[rk]; delta={}
  for sample in sorted(set(l['idlePssKiB'])&set(r['idlePssKiB'])):
   delta[sample]={p:None if any(x['idlePssKiB'][sample][p] is None for x in (l,r)) else (r['idlePssKiB'][sample][p]-l['idlePssKiB'][sample][p])/1024 for p in ('phone','tv')}
  def dif(key,p,scale=1):
   a,b=[x[key][p] for x in (l,r)]
   return None if a is None or b is None else (b-a)*scale
  a,b=l['hwuiMs']['p95'],r['hwuiMs']['p95']
  details.append({'series':number,'hwuiP95Ratio':None if not a or b is None else b/a,'heavy32msDifferencePp':r['heavyFramePercent_gt32ms_notJank']-l['heavyFramePercent_gt32ms_notJank'],
   'addedIdleOwnedPssMiB':delta,'activeSampledPeakDeltaMiB':{p:dif('activePssKiB_maxSampled',p,1/1024) for p in ('phone','tv')},
   'activeCpuDifferencePpOfOneCore':{p:dif('activeAvgCPU_oneCorePercent',p) for p in ('phone','tv')},'observedMinuteSpan':min(l['activeSeconds'],r['activeSeconds'])/60})
 pairs[left+'-'+right]=details
out.joinpath('paired-effects.json').write_text(json.dumps({'CU':'same product SHA; baseline U reused','effects':pairs,
 'notice':'Pairwise changes are descriptive. No clock subtraction between devices, no subtraction of percentiles as causal subphase latency. Activity, ACK, physical input and independent WebView/system graphics need separate tests. P95 of 2 or 3 first frames is omitted, no cold launch claims.'},indent=2))

missing={k:v['requiredMetricsMissing'] for k,v in res.items() if v['requiredMetricsMissing']}
out.joinpath('measurement-coverage.json').write_text(json.dumps({'missing':missing,'status':'INCONCLUSIVE' if missing else 'observed-required-counters','scope':'smoke never proves full budgets'},indent=2))
if os.environ.get('LAB_PHASE')=='full' and (len(res)!=9 or missing):raise SystemExit('Full comparison inconclusive: legs or required counters missing')
