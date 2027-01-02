import json,sys,math,collections
from pathlib import Path
p=Path(sys.argv[1]);res={}
for f in sorted(p.rglob('nav-*.json')):
 r=json.loads(f.read_text());a=[t for t in r['phases'] if t['tab']=='streams' and t['iteration']];w=[t for t in r['phases'] if t['tab']=='streams' and not t['iteration']]
 assert len(a)==24 and len(w)==1 and not r['mutations']
 row={k:round(sorted(t[k] for t in a)[math.ceil(.95*len(a))-1]/1000,3) for k in ('total','gesture','firstPump','advancePump','lastPump')}
 row.update(tree=w[0]['warmupTree'],n=len(a),scope_calls=dict(collections.Counter(json.dumps(t['deltas'],sort_keys=True) for t in a)))
 label='/'.join(f.parts[-3:-1]);print('PHASE',label,json.dumps(row));res[label]=row
(p/'report.json').write_text(json.dumps(res,indent=2))
