"""Proposed acceptance policy for a local service explicitly returning Retry-After: 120.
Run on the text outputs of probe.sh and projection.sh. Application code is untouched.
"""
import sys
from pathlib import Path
def parse(filename,n):
    lines=Path(filename).read_text(encoding="utf-8").splitlines()
    if len(lines)!=3*n or lines[:n]!=lines[n:2*n] or lines[:n]!=lines[2*n:]:
        raise ValueError("Missing or inconsistent observations")
    rows={line.split()[0]:dict(token.split('=',1) for token in line.split()[1:]) for line in lines[:n]}
    if len(rows)!=n: raise ValueError("Repeated labels")
    return rows
def time_ok(x):
    return x.isdigit() and 115<=int(x)<=120
a=parse(sys.argv[1],12)
b=parse(sys.argv[2],4)
failed=[]
def check(key, passed):
    print(('PASS ' if passed else 'FAIL ')+key)
    if not passed:failed.append(key)
for code in ('429','503'):
    for path in ('download','indexer','indexerstatus','search','mixed'):
        key=path+'-'+code
        row=a[key]
        first,wait,kept=row['first'].split('/')
        check(key+' local wait',row['refused1']=='1' and row['refused2']=='0' and
            time_ok(wait) and (path!='mixed' or kept=='1'))
    for mode in ('download','mixed'):
        key=mode+'-'+code
        row=b[key]
        check(key+' UI transport',time_ok(row['retry']) and time_ok(row['tvRetry']) and
              (mode!='mixed' or (row['items']=='1' and row['tvPartial']=='1/2')))
    row=a['otherQueue-'+code]
    check('otherQueue-'+code+' no IO',row['firstRows']=='4' and row['newGET']=='0')
    check('otherQueue-'+code+' remove unusable continuation',row['remaining']=='0')
print('failed:',len(failed))
sys.exit(bool(failed))
