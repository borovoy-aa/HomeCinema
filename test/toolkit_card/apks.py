import hashlib,json,sys,zipfile
from pathlib import Path
src,out=map(Path,sys.argv[1:])
def entries(p):
 with zipfile.ZipFile(p) as z:
  return {i.filename:hashlib.sha256(z.read(i)).hexdigest() for i in z.infolist() if not i.is_dir() and not i.filename.upper().startswith('META-INF/')}
allmaps={v:entries(src/(v+'.apk')) for v in ('U','D0','D1')}
def delta(a,b):
 return sorted(k for k in set(a)|set(b) if a.get(k)!=b.get(k))
same=delta(allmaps['D0'],allmaps['D1'])
# Flutter may also materialize changed asset manifests. No Android/TV/native change allowed.
if 'lib/arm64-v8a/libapp.so' not in same or any(k!='lib/arm64-v8a/libapp.so' and not k.startswith('assets/flutter_assets/') for k in same):raise ValueError(('Invalid flag isolation',same))
if len({m['assets/tv.apk'] for m in allmaps.values()})!=1: raise ValueError('Embedded TV differences')
out.write_text(json.dumps({'U-D0':delta(allmaps['U'],allmaps['D0']),'D0-D1':same,'tvEmbeddedSha':allmaps['U']['assets/tv.apk'],'dartAotHashes':{v:m['lib/arm64-v8a/libapp.so'] for v,m in allmaps.items()}},indent=2))
