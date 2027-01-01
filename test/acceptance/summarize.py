"""Full acceptance requires independent raw evidence, not just summary counters."""
from pathlib import Path
import json,re,math
base=Path('build/acceptance-soak')
def rows(name):
    p=base/name
    return [json.loads(x) for x in p.read_text().splitlines()] if p.exists() else []
def stats(xs):
    a=sorted(xs);out={'n':len(a)}
    if a:
        out.update(min=a[0],max=a[-1],p50=a[math.ceil(.5*len(a))-1])
        if len(a)>=20:out['p95']=a[math.ceil(.95*len(a))-1]
        if len(a)>=100:out['p99']=a[math.ceil(.99*len(a))-1]
    return out

def require(condition,message):
    if not condition:raise AssertionError(message)

def overlap(play,events):
    # Every operation pair is an actual begin and successful candidate result.
    # Host timestamps recorded on both sides use CLOCK_MONOTONIC on same runner.
    ops=[]
    require(len(events)%2==0 and len(events)>=200,'Missing real search events')
    for begin,end in zip(events[::2],events[1::2]):
        require(begin['kind']=='begin' and end['kind']=='end' and end['result']=='PASS'
                and (begin['phase'],begin['seq'])==(end['phase'],end['seq'])
                and begin['mono']<=end['mono'],'Unpaired/failed query interval')
        ops.append((begin['phase'],begin['seq'],begin['mono'],end['mono']))
    mandatory=[seq for phase,seq,*_ in ops if phase=='SEARCH']
    extra=[seq for phase,seq,*_ in ops if phase=='EXTRA']
    require(mandatory==list(range(1,101)) and extra==list(range(1,len(extra)+1)) and len(extra)<=20,
            'Invalid mandatory/supplemental query sequence')
    require([phase for phase,*_ in ops]==['SEARCH']*100+['EXTRA']*len(extra),'Unexpected query phase order')
    gaps=[n[2]-p[3] for p,n in zip(ops,ops[1:])]
    require(all(0<=g<=75 for g in gaps),'Search workload had a gap over 75s or overlapping operation')
    live_start,live_end=ops[0][2],ops[-1][3]
    require(live_end-live_start>=3600,'Search workload interval is under one hour')
    confirmed=0;previous_end=None;window_gaps=[]
    for cycle in play:
        a,b,delta=(cycle[k] for k in ('activeStartMono','activeEndMono','positionAdvancedSeconds'))
        report=cycle['reports'];times=cycle['reportMono']
        require(len(report)==len(times) and all(x<=y for x,y in zip(times,times[1:])),'Report time sequence invalid')
        first=next((r for r,t in zip(report,times) if t==a and r[0]=='playing' and r[3]==360 and r[4]>0),None)
        last=next((r for r,t in zip(report,times) if t==b and r[0]=='playing' and r[3]==360 and r[4]>0),None)
        require(first is not None and last is not None and (last[1]-first[1])/1000==delta
                and delta>=75 and b-a>=74 and any(r[0]=='ended' for r in report)
                and not any(r[0]=='failed' for r in report) and bool(cycle['ranges']),'TV frame/progress/terminal evidence invalid')
        require(math.isclose(cycle['activeSeconds'],min(b-a,delta),abs_tol=.001),'Active cycle duration inconsistent')
        if previous_end is not None:
            gap=a-previous_end;require(0<=gap<=90,'TV workload interruption over 90s or overlapping cycle');window_gaps.append(gap)
        previous_end=b
        # The position advance may include stalls. Subtract the entire
        # non-progress budget from the intersecting duration; even if all
        # non-progress occurred in the overlap, this lower bound holds.
        intersect=max(0,min(b,live_end)-max(a,live_start))
        lower=max(0,intersect-max(0,(b-a)-delta))
        confirmed+=lower
    wall=max(0,min(live_end,play[-1]['activeEndMono'])-max(live_start,play[0]['activeStartMono']))
    require(wall>=3600 and confirmed>=3600,'Insufficient simultaneous live-search and position-confirmed TV workload')
    return {'overlapWallSeconds':wall,'positionConfirmedOverlapLowerBoundSeconds':confirmed,
            'searchWorkloadSeconds':live_end-live_start,'searchMaxInterOperationGapSeconds':max(gaps,default=0),
            'tvMaxInterCycleGapSeconds':max(window_gaps,default=0),'supplementalQueries':len(extra),
            'searchLiveStartMono':live_start,'searchLiveEndMono':live_end}

def main():
    search=(base/'search.log').read_text() if (base/'search.log').exists() else ''
    found=re.findall(r'^SEARCH (\d+) \d+ (\d+) \d+ PASS$',search,re.M)
    remote=rows('remote.jsonl');play=rows('playback.jsonl');resource=rows('tv-resource.jsonl')
    summary={'searchMs':stats([int(ms) for _,ms in found]),'searchExpected':100,
             'remoteAckMs':stats([r['ms'] for r in remote]),'remoteExpected':1000,
             'firstFrameUpperBoundMs':stats([r['firstFrameObservationMs'] for r in play]),'playbackExpected':50,
             'resourceSamples':len(resource),'visibleFocusUpperBoundMs':stats([r['visibleUpperBoundMs'] for r in rows('focus.jsonl')]),
             'notes':['ACK is not visual focus latency','Video is native 360p, not proof of 4K',
                      'Position-confirmed overlap with a live paced search workload is not 60 uninterrupted minutes of decoded frames or continuous search RPCs',
                      'Phone Prowlarr JVM on Linux is not ARM64 phone APK','Missing results remain missing']}
    try:
        require((base/'search-summary.json').is_file() and (base/'tv-summary.json').is_file(),'Missing full summary; smoke cannot satisfy acceptance')
        a=json.loads((base/'search-summary.json').read_text());b=json.loads((base/'tv-summary.json').read_text())
        require(a.get('mode')=='full' and b.get('mode')=='full' and a['operations']==100 and b['playbackCycles']==50
                and b['remoteCommands']==1000 and b['reconnects']==30 and a['seconds']>=3600 and b['activeSeconds']>=3600,
                'Not a complete full acceptance experiment')
        require([int(i) for i,_ in found]==list(range(1,101)),'Missing/duplicate search results')
        require({int(i) for i,n in a['physicalBySequence'].items() if n>0}==set(range(1,101)),'Missing actual provider GET IDs')
        require([x['seq'] for x in remote]==list(range(1,1001)),'Missing/duplicate real remote ACK')
        require([x['cycle'] for x in play]==list(range(1,51)),'Missing/duplicate playback cycles')
        require([x['cycle'] for x in play if x['reconnectVerified']]==list(range(1,31)),'Missing reconnect evidence')
        require(math.isclose(sum(c['activeSeconds'] for c in play),b['activeSeconds'],abs_tol=.001),'Summary does not match raw active windows')
        timing=overlap(play,rows('search-events.jsonl'))
        require({int(i) for i,n in a['supplementalPhysicalBySequence'].items() if n>0}
                ==set(range(1,timing['supplementalQueries']+1)),'Missing supplementary provider GET IDs')
        summary.update(timing);summary['gate']='PASS'
    except Exception as error:
        summary['gate']='FAIL';summary['gateReason']=str(error)
        raise
    finally:
        (base/'statistics.json').write_text(json.dumps(summary,indent=2));print(json.dumps(summary,indent=2))
if __name__=='__main__':main()
