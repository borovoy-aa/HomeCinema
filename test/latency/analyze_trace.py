#!/usr/bin/env python3
"""Analyse an exact test application's Perfetto cold-start slices from its observed PID, not a fork-time package alias."""
import argparse,csv,io,json,re,subprocess
from pathlib import Path
from collections import Counter,defaultdict
from matrix_rules import distribution
HERE=Path(__file__).resolve().parent

def run(tp,trace,sql):
    p=subprocess.run([str(tp),'-Q',sql,str(trace)],capture_output=True,text=True,timeout=90,check=True)
    return p.stdout
def analyse(tp,root):
    raw=root/'traced.jsonl'
    if not raw.is_file():raise ValueError('trace ledger missing')
    out=[]; failures=[]
    for line in raw.read_text().splitlines():
        row=json.loads(line); label=row['version']; scenario=row.get('scenario',''); name='trace-'+label+('-'+scenario if scenario else '')
        p=root/name
        if not re.fullmatch(r'trace-[ABC](?:-[a-z0-9]+)?',name):raise ValueError(name)
        trace=p/'startup.pftrace'
        if row.get('outcome')!='ok' or not trace.is_file():
            failures.append(name+': no successful observed target');continue
        pid=row.get('processAfterLaunch','')
        if not re.fullmatch(r'[1-9][0-9]{0,7}',pid):raise ValueError('invalid device PID')
        proc=list(csv.DictReader(io.StringIO(run(tp,trace,'SELECT upid,pid,name FROM process WHERE pid='+pid))))
        if len(proc)!=1:raise ValueError('missing or ambiguous process identity: '+str(proc))
        data={}
        for q in ('frames','slices','scheduler','loss'):
            sql=(HERE/(q+'.sql')).read_text().replace('__PID__',pid)
            res=run(tp,trace,sql);(p/(q+'.csv')).write_text(res);data[q]=list(csv.DictReader(io.StringIO(res)))
        app=[s for s in data['slices'] if s.get('pid')==pid]
        if not app or not data['scheduler'] or not data['frames']:
            failures.append(name+': missing app slices/scheduler/frames')
        if data['loss']:failures.append(name+': trace loss/errors, review before attributing')
        def wall(s):return int(s['dur'])/1e6
        def summary(rs):return distribution([wall(s) for s in rs])
        groups={
          'mainDoFrame':[s for s in app if s['tid']==pid and s['slice'].startswith('Choreographer#doFrame ')],
          'renderDrawFrames':[s for s in app if s['thread']=='RenderThread' and s['slice'].startswith('DrawFrames ')],
          'shaderCompile':[s for s in app if s['thread']=='RenderThread' and s['slice']=='shader_compile'],
          'shadowOp':[s for s in app if s['thread']=='RenderThread' and 'Shadow' in s['slice']],
          'eglSwap':[s for s in app if s['thread']=='RenderThread' and s['slice']=='eglSwapBuffersWithDamageKHR'],
          'explicitGC':[s for s in app if 'GC:' in s['slice'] or 'Wait For Concurrent GC' in s['slice']]}
        ff=[f for f in data['frames'] if f.get('pid')==pid and 'TvPlayback' in f.get('layer_name','')]
        sf=[f for f in data['frames'] if f.get('process')=='/system/bin/surfaceflinger']
        out.append({'trial':name,'pid':pid,'perfettoProcessAlias':proc[0]['name'],'frameTimelineLayers':Counter(f['layer_name'] for f in ff),
                    'distinctAppTokens':len({f['surface_frame_token'] for f in ff}), 'coincidentDisplayTokens':len({f['display_frame_token'] for f in ff}&{f['display_frame_token'] for f in sf}),
                    'jankTypesPerLayerEvent':Counter(f['jank_type'] for f in ff),
                    'spansMs':{k:summary(a) for k,a in groups.items()},
                    'shaderCompileSumMs':round(sum(map(wall,groups['shaderCompile'])),3),
                    'mainRepresentative':sorted(([wall(s),s['slice'],s['ts']] for s in app if s['tid']==pid),reverse=True)[:10],
                    'renderRepresentative':sorted(([wall(s),s['slice'],s['ts']] for s in app if s['thread']=='RenderThread'),reverse=True)[:10],
                    'traceErrorsOrLoss':data['loss']})
    (root/'trace-summary.json').write_text(json.dumps({'rows':out,'limitations':failures},ensure_ascii=False,indent=2))
    if failures:raise SystemExit('; '.join(failures))
if __name__=='__main__':
 p=argparse.ArgumentParser();p.add_argument('--processor',type=Path,required=True);p.add_argument('--evidence',type=Path,required=True);a=p.parse_args()
 analyse(a.processor.resolve(),a.evidence)
