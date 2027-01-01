"""Validate authentic CodSpeed data; do not substitute source or extrapolate percentiles."""
import csv, json, math, re, statistics, subprocess, sys
from collections import Counter, defaultdict
from pathlib import Path

R = {'uid_stream','uid_fast','proc_stat','metadata_80k','pulse_256'}
J = {'AdbWireBenchmark::push','AdbWireBenchmark::shell','GuestTarBenchmark::extract'} | {
    f'TorrentMagnetBenchmark::{parser}[{fixture}]' for parser in ('jniParser','javaParser') for fixture in ('single','season')}
def require(condition, reason):
    if not condition: raise ValueError(reason)
def names(values, expected):
    require(Counter(list(values)) == Counter(list(expected)),'benchmark URI set/count mismatch')
def simulation(path):
    got={}
    for file in path.rglob('*.out'):
        bench=None; fields=None
        with file.open('r',errors='strict') as f:
            for line in f:
                if line.startswith('desc: Trigger:'):
                    key=line.strip().split('bench/rust/metrics.rs::')
                    bench=key[-1] if len(key)==2 else None
                elif line.startswith('events:'): fields=line.split()[1:]
                elif line.startswith('totals:') and bench:
                    counts=list(map(int,line.split()[1:])); require(fields and len(counts)==len(fields), 'incomplete events')
                    require(bench not in got,'duplicate simulated URI')
                    got[bench]=dict(zip(fields,counts)); require(got[bench]['Ir']>0,'empty simulation')
                    bench=None
    names(got,R); return got
def walltime(path):
    result={}
    for file in path.rglob('*.json'):
        row=json.loads(file.read_text())
        if not isinstance(row,dict) or row.get('instrument',{}).get('type')!='walltime':continue
        for item in row['benchmarks']:
            uri=item['uri'].split('::')
            name=uri[-2].split('.')[-1]+'::'+uri[-1]; s=item['stats']
            require(name not in result and s['rounds']==5, 'duplicate URI or wrong number of rounds')
            values=[s[k] for k in ('min_ns','q1_ns','median_ns','q3_ns','max_ns')]
            require(all(math.isfinite(x) and x>0 for x in values) and values==sorted(values),'invalid walltime stats')
            result[name]=s
    names(result,J); return result
def memory(path):
    import msgpack
    ts=list(path.rglob('ExecutionTimestamps.msgpack')); require(len(ts)==1,'missing/ambiguous eBPF timestamps')
    markers=msgpack.unpackb(ts[0].read_bytes(),raw=False)
    uris=sorted(markers['uri_by_ts']); names([u.split('::')[-1] for _,u in uris],R)
    require(len(markers['markers'])>=10,'missing benchmark boundaries')
    md=json.loads((path/'memtrack.metadata').read_text()); require(md.get('version')==1,'unknown eBPF metadata')
    files=sorted(path.rglob('*.MemtrackArtifact.msgpack'))
    require(len(files)>0 and all(f.stat().st_size>0 for f in files),'missing eBPF events')
    from heap import raw_heap
    raw=raw_heap(files,markers)
    return {'streams':len(files),'markers':len(markers['markers']),'allocation_evidence':raw,'uris':[u for _,u in uris],
            'status':'raw eBPF stream, not a CodSpeed cloud-derived byte count'}
def main(path):
    errors=[];out={}; desc=[]
    for mode,fn in [('walltime',walltime),('simulation',simulation),('memory',memory)]:
        for order in ('ABC','BCA','CAB'):
            for v in order:
                tag=f'{mode}-{order}-{v}'; p=path/tag
                try:
                    require((p/'status').read_text().strip()=='0','CLI did not exit normally')
                    out[tag]=fn(p/'profile')
                except (OSError,ValueError,TypeError,KeyError,IndexError,subprocess.SubprocessError) as e:errors.append(f'{tag}: {e}')
    if all(f"walltime-{r}-{v}" in out for r in ("ABC","BCA","CAB") for v in "ABC"):
        for name in sorted(J):
            per={v:[out[f'walltime-{r}-{v}'][name]['median_ns'] for r in ('ABC','BCA','CAB')] for v in 'ABC'}
            median={v:statistics.median(xs) for v,xs in per.items()}
            desc.append(dict(benchmark=name, per_run_median_ns=per, median_of_medians_ns=median,
                       diff_C_minus_A_percent=100*(median['C']/median['A']-1),diff_C_minus_B_percent=100*(median['C']/median['B']-1)))
    (path/'summary.json').write_text(json.dumps({'issues':errors,'raw_evidence':out,'jmh':desc,'scope':
            'Standard runner: simulation raw event counts, eBPF raw streams, 7 JMH. Not software-rendering or physical Android timings. No JMH operation p95/p99 from aggregate quantiles.'},indent=2))
    if errors:raise SystemExit('\n'.join(errors))
if __name__=='__main__':main(Path(sys.argv[1]))
