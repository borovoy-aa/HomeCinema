"""Parser regression only. Synthetic metadata, not performance observations."""
from pathlib import Path
import tempfile,json
from report import EXPECTED,ORDER,compare
with tempfile.TemporaryDirectory() as d:
    base=Path(d)
    for i,tag in enumerate(ORDER):
        dest=base/tag/'profile'/'results';dest.mkdir(parents=True)
        (base/tag/'exit-code.txt').write_text('0')
        entries=[{'uri':'bench/example.java::dev.hck.homecinema.'+n,'stats':{
                  'min_ns':90+i,'median_ns':100+i,'max_ns':110+i,'q1_ns':95+i,'q3_ns':105+i,
                  'mean_ns':100+i,'stdev_ns':2,'rounds':5}} for n in sorted(EXPECTED)]
        (dest/'1.json').write_text(json.dumps({'instrument':{'type':'walltime'},'creator':{'name':'synthetic'},'benchmarks':entries}))
    r=compare(base)
    assert len(r)==len(EXPECTED) and all(x['minDelta_ns']==0 and x['delta_ns']==0 for x in r)
    assert all(x['roundsPerRun']==[5]*4 for x in r)
    f=base/ORDER[2]/'profile'/'results'/'1.json'
    j=json.loads(f.read_text());j['benchmarks'].pop();f.write_text(json.dumps(j))
    try:compare(base)
    except AssertionError:pass
    else:raise AssertionError('missing benchmark accepted')
    j['benchmarks'].append(j['benchmarks'][0]);f.write_text(json.dumps(j))
    try:compare(base)
    except AssertionError:pass
    else:raise AssertionError('duplicate URI accepted')
print('Synthetic profile parser PASS (4 checks; not measurements)')
