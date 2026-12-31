"""Regression targets for Dot. Run on three raw runs, or on logs from the bundle."""
import sys,csv,pathlib
root=pathlib.Path(sys.argv[1] if len(sys.argv)>1 else 'logs')
def read(p):return (root/p).read_text(encoding="utf-8").splitlines()
def trial(k,i):
    a=read(k+str(i))
    return [l for l in a if l.startswith('OBS ')] if k=='ui' else a
fail=0
def check(label,good):
    global fail
    if not good:fail+=1
    print('PASS' if good else 'FAIL',label)
def get(rows,p):
    return next(x for x in rows if x.startswith(p+' '))
for key,n in [('network',64),('repeat',54),('tv',20),('media',42),('js',7),('ui',34)]:
    rows=[trial(key,i) for i in [1,2,3]]
    check('3 comparable runs '+key,all(len(r)==n and r==rows[0] for r in rows))
for i in [1,2,3]:
    net=list(csv.DictReader(trial('network',i),delimiter='|'))
    tv,media,js,ui=[trial(k,i) for k in ('tv','media','js','ui')]
    print('RUN',i)
    repeat=trial('repeat',i)
    for k in ('indexer','indexerstatus','search','after','download'):
        check(k+' repeat preserves valid previous choices on short-lived failure',all('retained=true selected=true' in get(repeat,k+' '+c) for c in ('429','503')))
    check('matrix complete',len({(r['stage'],r['fault']) for r in net})==63)
    for k in ('after','download'):
        q=[r for r in net if r['stage']==k]
        check(k+' failure != empty',len(q)==9 and all(r['outcome'] not in ['empty','ready'] and r['invalid']=='0' for r in q))
        check(k+' TV distinguishes failures',all(get(tv,k+' '+c).split(' http=')[-1]!=get(tv,'empty 200').split(' http=')[-1] for c in ('401','403','429','500','503','200')))
    check('mixed retains 1 and reports partial',all('phone=partial ' in x and 'rows=1 ' in x for x in tv if x.startswith('mixed ')))
    check('ordinary controls', 'rows=0 ' in get(tv,'empty 200') and 'rows=4 ' in get(tv,'ok 200'))
    for stage in ['indexer','indexerstatus','search','after','download','indexerproxy','proxy2']:
        rs=[x for x in net if x['stage']==stage and x['fault'] in ['429','503']]
        check(stage+' respects delay',len(rs)==2 and all(r['repeatHits']=='0' for r in rs))
    check('more preserves tracker','tracker=true' in get(js,'bare'))
    check('complete and fail keep terminal status',all('expiry=0' in get(js,k) for k in ['complete','fail']))
    check('dedupe before quota','shown=2 ' in get(media,'online dups'))
    check('unsupported row distinct from empty',get(media,'online empty').split(' status=') [1:]!=get(media,'online invalid').split(' status=')[1:])
    check('mixed descriptor not advertised if rejected',not ('advertised=[720p]' in get(media,'quality mixed') and 'selectable=rejected' in get(media,'quality mixed')))
    check('numeric quality names agree',all('advertised=[auto]' not in get(media,'quality '+k) for k in ('720','1080')))
    check('file cap visible or paginated',all('shown=128 fields=[files, status]' not in get(media,'files '+k) for k in ('129','512')))
    check('Flutter status recovery',all('last=ended' in x for x in ui if x.startswith('OBS status ')))
    check('Flutter no stale actions',not any('action=true' in x for x in ui))
    check('Flutter assertions',(root/('ui%d.rc'%i)).read_text().strip()=='0')
if (root/'lampa_edge').exists():
    a=read('lampa_edge')
    check('Lampa tracker','True' in get(a,'merge1').split('merge2')[-1])
    check('Lampa completion','истёк' not in get(a,'after46.5'))
else:check('Lampa browser evidence missing',False)
print('Failed checks incl. repeats:',fail)
sys.exit(int(fail>0))
