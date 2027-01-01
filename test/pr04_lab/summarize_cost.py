import glob, math, re, statistics, sys
from pathlib import Path
root=Path(sys.argv[1])
seq=[]
for name in sorted(glob.glob(str(root/'*.txt'))):
    text=Path(name).read_text()
    got=re.findall(r'PR04_RAW ([DP]) (BUILD|CHOICE) ([0-9,]+)',text)
    assert len(got)==2 and all(len(n.split(','))==35 for v,op,n in got),name
    seq.append([(v,op,[int(x) for x in n.split(',')]) for v,op,n in got])
assert [p[0][0] for p in seq]==list('DPPDDP')
res=['Unit: host widget-test us; virtual animation clock; not Android/GPU/real TV latency.']
for v in 'DP':
    for kind in ('BUILD','CHOICE'):
        windows=[ns for pair in seq for vv,kk,ns in pair if (vv,kk)==(v,kind)]
        vals=sorted(x for ws in windows for x in ws)
        res.append(f'{v} {kind} n={len(vals)} p50={statistics.median(vals)} p95={vals[math.ceil(.95*len(vals))-1]} max={max(vals)} window-medians={[statistics.median(ws) for ws in windows]}')
report='\n'.join(res); (root/'summary.txt').write_text(report+'\n'); print(report)
