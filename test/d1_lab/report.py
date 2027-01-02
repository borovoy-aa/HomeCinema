import json, math, sys, os, statistics as st
from pathlib import Path
p=Path(sys.argv[1])
def q(a,f):return sorted(a)[math.ceil(len(a)*f)-1]
report={}
for geom in ['360.0-1.0','412.0-1.0','412.0-2.0']:
    arm={k:[] for k in 'U01'}; paired={k:[] for k in 'U0'}
    for block in 'U01 10U 01U U10 1U0 0U1'.split():
        percent={}
        for k in arm:
            row=json.loads((p/block/k/('nav-'+geom+'.json')).read_text())
            assert row['sha']==os.environ['REF' if k=='U' else 'SUT'] and row['mode']==(k!='0') and not row['mutations'] and len(row['warmHopWallUs'])==120
            a=row['warmHopWallUs'];arm[k]+=a;percent[k]=q(a,.95)
        for k in paired: paired[k].append(round(percent['1']/percent[k],5))
    arms={k:dict(n=len(a),p50_us=q(a,.5),p95_us=q(a,.95),p99_us=q(a,.99),max_us=max(a)) for k,a in arm.items()}
    co={k:dict(block_p95_ratios=v,pooled_ratio=arms['1']['p95_us']/arms[k]['p95_us'],blocks_over=sum(x>1.05 for x in v),cutoff=1.05) for k,v in paired.items()}
    report[geom]=dict(arms=arms,comparisons=co)
    print('STRICT',geom,json.dumps(report[geom],separators=(',',':')))
(p/'summary.json').write_text(json.dumps(report,indent=2))
# No pass if any requested comparison exceeds +5%; preserve raw evidence even on failure.
sys.exit(int(any(c['pooled_ratio']>1.05 or c['blocks_over'] for v in report.values() for c in v['comparisons'].values())))
