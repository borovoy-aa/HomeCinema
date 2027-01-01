import json,math,statistics,sys
from pathlib import Path
def stats(v):
    s=sorted(v)
    if not s:raise ValueError('missing samples')
    def q(p):return s[math.ceil(p*len(s))-1]
    return dict(n=len(s),p50=q(.5),p95=q(.95) if len(s)>=20 else None,p99=q(.99) if len(s)>=100 else None,max=s[-1],sd=statistics.pstdev(s))
def require(x,msg):
    if not x:raise ValueError(msg)
def read(p):return json.loads(p.read_text())
def rows(p):return [json.loads(s) for s in p.read_text().splitlines()]
def metrics(root,leg,mode):
    d=root/leg
    require(read(d/'leg.json')=={'leg':leg,'mode':mode,'rc':0},'invalid leg')
    inner=d/'smoke' if mode=='smoke' else d
    s,t=read(inner/'search-summary.json'),read(inner/'tv-summary.json')
    n,q,c,r=(2,2,10,2) if mode=='smoke' else (50,100,1000,30)
    require(s['mode']==t['mode']==mode,'mixed mode')
    require((t['playbackCycles'],s['operations'],t['remoteCommands'],t['reconnects'])==(n,q,c,r),'incomplete')
    require(set(map(int,s['physicalBySequence']))==set(range(1,q+1)) and all(x>0 for x in s['physicalBySequence'].values()),'no real query')
    if mode=='full':require(read(d/'statistics.json')['gate']=='PASS','mandatory overlap gate failed')
    p,rem=rows(inner/'playback.jsonl'),rows(inner/'remote.jsonl')
    require([x['seq'] for x in rem]==list(range(1,c+1)) and [x['cycle'] for x in p]==list(range(1,n+1)),'raw counts')
    require(all(x['ranges'] and any(y[0]=='ended' for y in x['reports']) and not any(y[0]=='failed' for y in x['reports']) for x in p),'playback evidence absent')
    require(sum(bool(x['reconnectVerified']) for x in p)==r,'reconnects missing')
    return {'remoteAckMs':stats([x['ms'] for x in rem]),'firstFrameObservedUpperMs':stats([x['firstFrameObservationMs'] for x in p]),'searchMs':stats([int(x.split()[3]) for x in (inner/'search.log').read_text().splitlines() if x.startswith('SEARCH ') and x.endswith(' PASS')]),'positionConfirmedSeconds':sum(x['activeSeconds'] for x in p),'actualProviderGET':s['physical_search_requests'],'rawResourceSnapshots':len(rows(inner/'tv-resource.jsonl'))}
def report(root,mode):
    order=['01-A','02-C','03-C','04-A','05-A','06-C'] if mode=='smoke' else ['07-C','08-A']
    return {'mode':mode,'order':order,'samplesByLeg':{leg:metrics(root,leg,mode) for leg in order},'limitations':'Host ADB ACK, not physical tap-to-screen; observed first-frame upper bound is not panel presentation. Short series are gates only; one full pair remains order-confounded; no universal causal latency verdict.'}
if __name__=='__main__':print(json.dumps(report(Path(sys.argv[1]),sys.argv[2]),indent=2))
