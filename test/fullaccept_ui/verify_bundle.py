"""Validate provenance and required artifacts, not visual quality. One pass only."""
import argparse, hashlib, json, re, struct
from pathlib import Path
p=argparse.ArgumentParser()
p.add_argument('folder',type=Path)
p.add_argument('--sha',required=True)
p.add_argument('--surface',nargs='+',choices=['phone','tv','panel'],default=['phone','tv','panel'])
args=p.parse_args()
if not re.fullmatch(r'[0-9a-f]{40}',args.sha): p.error('--sha needs a full git revision')
routes=set('home cinema sources extensions catalog televisions files streams settings browser phoneResources resourceCharts resourceModules diagnostics appearance recovery backup advanced station'.split())
rows=[]
def screenshot(where,name,size,saved_hash=None):
    if not name or Path(name).name!=name: raise AssertionError(('invalid PNG name',name))
    data=(where/name).read_bytes()
    assert data[:8]==b'\x89PNG\r\n\x1a\n' and tuple(size)==struct.unpack('>II', data[16:24]), (name,size)
    digest=hashlib.sha256(data).hexdigest()
    if saved_hash: assert digest==saved_hash,(name,'hash')
    rows.append({'surface':where.name,'screen':name,'sha256':digest,'size':size})
for surface in args.surface:
    where=args.folder/surface
    if surface=='phone':
        for w,h in [(320,640),(360,800),(412,915)]:
            for scale in [1.0,1.3,2.0]:
                tag=f'{w}x{h}-x{scale}'
                obs=json.loads((where/f'{tag}.json').read_text())
                assert obs['sha']==args.sha and obs['viewport']==tag
                records=obs['rows']
                assert len(records)==len(routes) and {r['page'] for r in records}==routes
                for r in records:
                    assert r['size']==tag and r['stepsToEnd']>=0
                    wanted=w==360 and scale==1 or w==320 and scale==2 and r['page'] in {'home','sources','televisions','phoneResources'}
                    assert bool(r['screenshot'])==wanted
                    if wanted:screenshot(where,r['screenshot'],[w,h])
    else:
        obs=json.loads((where/'manifest.json').read_text())
        assert len(obs)==(14 if surface=='panel' else 10), (surface,len(obs))
        for r in obs:
            assert r['sha']==args.sha
            if 'screen' in r and r['screen']:
                screenshot(where,r['screen'],r['viewport'] if surface=='panel' else r['size'],r['sha256'])
            if surface=='tv':
                assert float(r['fontScale'])==2 and (where/r['xml']).is_file()
        if surface=='panel':
            assert {r['state'] for r in obs}=={'monitor','cinema','television','files','streams','settings','503 → recovered'}
        else:
            assert {r['action'] for r in obs}=={'home','choose-files','offline-files','back-from-files','returned-to-cinema'}
    expected={'phone':23,'panel':4,'tv':4}[surface]
    names={r['screen'] for r in rows if r['surface']==surface}
    assert len(names)==expected and names=={f.name for f in where.glob('*.png')},(surface,'missing or stale PNG')
print(json.dumps({'sha':args.sha,'verified':args.surface,'artifacts':rows},ensure_ascii=False,indent=2))
