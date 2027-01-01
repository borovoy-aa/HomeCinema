"""Local allocation events inside the Rust integration's measured round, not process RSS or cloud-normalized metrics."""
import bisect, subprocess
from pathlib import Path
from collections import Counter
import msgpack, zstandard

def windows(data):
    # Pinned codspeed-rust 6.2.0 calls set_executed_benchmark AFTER stop_benchmark;
    # FIFO timestamps and round timestamps share CLOCK_MONOTONIC on the runner.
    names=sorted(data['uri_by_ts'])
    rounds=[]
    pending=None
    for marker in data['markers']:
        if len(marker)!=1:raise ValueError('unexpected marker')
        tag,t=next(iter(marker.items()))
        if tag in ('BenchmarkStart','RoundStart'):
            if pending is not None:raise ValueError('overlapping starts')
            pending=t
        elif tag in ('BenchmarkEnd','RoundEnd'):
            if pending is None or t<pending:raise ValueError('unpaired end')
            rounds.append((pending,t));pending=None
    if pending is not None or len(rounds)!=len(names):raise ValueError('missing or ambiguous measured rounds')
    result=[]; previous=-1
    for (u,v),(announced,uri) in zip(rounds,names):
        if not previous<u<=v<=announced:raise ValueError('inconsistent range/name order')
        result.append((u,v,uri));previous=announced
    return result
def aggregate(events):
    live={};curr=peak=allocs=gross=unknown_frees=0; pids=set()
    for ts,pid,addr,kind,size,old_addr in sorted(events,key=lambda a:a[0]):
        pids.add(pid);key=(pid,addr)
        if kind=='Free' or (kind=='Realloc' and old_addr is not None):
            # A failed realloc has null result and nonzero size; original remains live.
            if kind=='Realloc' and addr==0 and size>0:continue
            dying=key if kind=='Free' else (pid,old_addr)
            if dying in live:curr-=live.pop(dying)
            elif dying[1]:unknown_frees+=1
        if kind!='Free' and addr:
            if key in live:raise ValueError('duplicate allocation without intervening free')
            live[key]=size;curr+=size;gross+=size;allocs+=1;peak=max(peak,curr)
    if len(pids)>1:raise ValueError('attribution ambiguous: mixed processes within one Rust round')
    return {'local_peak_live_bytes_from_in_round_allocations':peak,'gross_allocated_bytes':gross,'allocations':allocs,
            'frees_of_preexisting_or_untracked_addresses':unknown_frees}
def raw_heap(files,data):
    ranges=windows(data);starts=[r[0] for r in ranges];events=[[] for _ in ranges]
    n_events=0
    for f in files:
        subprocess.run(['zstd','-q','-t',str(f)],check=True)
        with f.open('rb') as b, zstandard.ZstdDecompressor().stream_reader(b,read_across_frames=True) as d:
            unpack=msgpack.Unpacker(raw=False); read=last_complete=0
            while chunk:=d.read(131072):
                unpack.feed(chunk);read+=len(chunk)
                for e in unpack:
                    last_complete=unpack.tell()
                    if not isinstance(e,dict) or not {'timestamp','pid','type'}<=e.keys():raise ValueError('bad allocation event')
                    n_events+=1;t=e['timestamp'];i=bisect.bisect_right(starts,t)-1
                    if i<0 or t>ranges[i][1] or e['type'] not in ('Malloc','Free','Calloc','Realloc','AlignedAlloc'):continue
                    raw_size=0 if e['type']=='Free' else int(e['size'])
                    values=(t,e['pid'],e['addr'],e['type'],raw_size,e.get('old_addr'))
                    events[i].append(values)
                    if len(events[i])>2000000:raise ValueError('bounded parser limit exceeded')
            if last_complete!=read:raise ValueError('truncated MessagePack stream')
    if n_events==0:raise ValueError('no eBPF events, not evidence of zero allocations')
    return {uri:aggregate(ev) for (_,_,uri),ev in zip(ranges,events)}
