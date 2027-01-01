"""Export an allowlist of synthetic raw timings/resource snapshots, including partial runs."""
import json,re,shutil,sys
from pathlib import Path
src,dest=map(Path,sys.argv[1:3])
leg,mode,rc=sys.argv[3:]
allowed={'remote.jsonl','playback.jsonl','focus.jsonl','tv-resource.jsonl','search-events.jsonl','search-service-proc.jsonl','tv-summary.json','search-summary.json','tv-environment.json','statistics.json','bench-environment.txt','search.log'}
for p in src.rglob('*'):
    if not p.is_file() or p.name not in allowed: continue
    target=dest/p.relative_to(src);target.parent.mkdir(exist_ok=True,parents=True)
    if p.name=='search.log':
        lines=[s for s in p.read_text(errors='replace').splitlines() if re.fullmatch(r'(?:SEARCH|EXTRA) (?:[0-9]+ ){4}(?:PASS|FAIL)',s)]
        target.write_text('\n'.join(lines)+'\n')
    else: shutil.copyfile(p,target)
(dest/'leg.json').write_text(json.dumps({'leg':leg,'mode':mode,'rc':int(rc)},indent=2))
