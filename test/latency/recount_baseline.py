"""Recount unique UI rows from archived sampled gfxinfo; excludes flags for metrics, not window origin."""
import argparse,collections,csv,io,json,math,re,zipfile
def stats(X):
    x=sorted(X)
    return {'n':len(x),'p50':x[math.ceil(len(x)*.5)-1],'p95':x[math.ceil(len(x)*.95)-1],'max':x[-1]} if x else {'n':0}
def main():
    p=argparse.ArgumentParser();p.add_argument('zip');a=p.parse_args()
    with zipfile.ZipFile(a.zip) as z:
        source=z.read('acceptance-soak/revisions.txt').decode().strip()
        data=[json.loads(l) for l in z.open('acceptance-soak/tv-resource.jsonl')]
    rows={};starts={}
    for d in data:
        for w in re.split(r'^Window: ',d['framespace'],flags=re.M)[1:]:
            if 'TvPlayback' not in w.splitlines()[0]:continue
            r=[{k:int(v) for k,v in vs.items() if k and v} for vs in csv.DictReader(io.StringIO(w.split('---PROFILEDATA---')[1].strip()))]
            origin=min((m['IntendedVsync'] for m in r if m['IntendedVsync']>0),default=None)
            for m in r:
                ts=m['IntendedVsync']
                if m['Flags'] or not 0<ts<m['FrameCompleted']<2**62:continue
                rows[ts]=m;starts[ts]=min(starts.get(ts,origin),origin)
    groups=collections.defaultdict(list)
    for ts,m in rows.items():
        sec=(ts-starts[ts])//1000000000
        groups['all'].append(m);groups['first 1s' if sec==0 else 'second 1s' if sec==1 else 'after 2s'].append(m)
    output={'source':source,'snapshots':len(data),'windowOrigins':len(set(starts.values())),'groups':{}}
    for k,R in groups.items():
        g={'uniqueRows':len(R),'over100ms':sum((r['FrameCompleted']-r['IntendedVsync'])>100000000 for r in R)}
        valid=[r for r in R if 0<r.get('FrameDeadline',0)<2**62]
        g['finishedAfterAppDeadline']=sum(r['FrameCompleted']>r['FrameDeadline'] for r in valid)
        g['rowsWithAppDeadline']=len(valid)
        for a,b in [('IntendedVsync','FrameCompleted'),('DrawStart','SyncQueued'),('IntendedVsync','DrawStart'),('SwapBuffers','FrameCompleted')]:
            g[a+'..'+b+'Ms']=stats((r[b]-r[a])/1e6 for r in R if 0<r[a]<=r[b]<2**62)
        output['groups'][k]=g
    print(json.dumps(output,indent=2))
if __name__=='__main__':main()
