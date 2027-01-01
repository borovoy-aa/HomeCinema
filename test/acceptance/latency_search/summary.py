"""Evidence gate only for comparative search latencies, not a long-soak gate."""
import json, math, re, statistics, sys
from pathlib import Path

def read_block(info,log):
    if info.get('operations')!=55 or info.get('physical_search_requests')!=110:
        raise ValueError('expected two real local indexed GETs per search')
    source={'authorized.example.org':1,'independent.example.org':1}
    expect={str(i):source for i in range(1,56)}
    if info.get('modelSourceHits')!=expect or info.get('physicalBySequence')!={k:2 for k in expect}:
        raise ValueError('per-source/sequence evidence mismatch')
    samples=[]
    for row in log:
        if row.startswith('SEARCH_BEGIN '):continue
        m=re.fullmatch(r'SEARCH (\d+) (\d+) (\d+) (\d+) PASS',row)
        if not m or int(m[1])!=len(samples)+1 or int(m[4])<2:raise ValueError('missing candidate, sequence or result')
        samples.append(int(m[3]))
    if len(samples)!=55:raise ValueError('incomplete block')
    return samples[5:]

def distribution(values):
    if not values:raise ValueError('empty')
    v=sorted(values)
    def q(p):return v[math.ceil(len(v)*p)-1]
    return {'unit':'ms','n':len(v),'min':v[0],'p50':q(.5),'p95':q(.95),'p99':q(.99),'max':v[-1],
            'mean':statistics.mean(v),'stdev':statistics.pstdev(v)}

def main(d):
    results={k:[] for k in 'ABC'}; by_block={}
    for i,k in enumerate('ABCCBA',1):
        at=d/f'{i}{k}'
        v=read_block(json.loads((at/'search-summary.json').read_text()),(at/'search.log').read_text().splitlines())
        results[k]+=v;by_block[at.name]=distribution(v)
    final={'order':'ABCCBA','warmupsExcludedPerBlock':5,'quantile':'empirical nearest-rank; n=100 p99 descriptive only',
           'evidence':'real Prowlarr API to selectable candidates incl original trackers; not playback latency',
           'blocks':by_block,'byRevision':{k:distribution(v) for k,v in results.items()},'errors':0}
    print(json.dumps(final,indent=2));(d/'comparison.json').write_text(json.dumps(final,indent=2)+'\n')
if __name__=='__main__':main(Path(sys.argv[1]))
