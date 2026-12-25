#!/usr/bin/env python3
"""Stage only the fixed online runtime subset. No music, proxy, adult or store modules."""
from pathlib import Path
import json, shutil, sys

source, dest, license_file=map(Path,sys.argv[1:4])
revision=sys.argv[4]
patch=Path(sys.argv[5])
if dest.exists():
    shutil.rmtree(dest)
dest.mkdir(parents=True)
(dest/'wwwroot').mkdir()
(dest/'wwwroot/.keep').touch()
paths=['Core.dll','Core.runtimeconfig.json','Core.deps.json','Shared.dll',
       'libe_sqlite3.so','libvips.so.42','appsettings.Production.json',
       'runtimes/references','data/GeoLite2-ASN.mmdb','data/GeoLite2-Country.mmdb',
       'data/cloudflare','data/externalids.json','module/Online','plugins',
       'module/OnlineRUS/VkMovie','module/OnlineRUS/RutubeMovie']
for name in paths:
    p=source/name
    if not p.exists(): raise FileNotFoundError(p)
    target=dest/name
    target.parent.mkdir(parents=True,exist_ok=True)
    if p.is_dir(): shutil.copytree(p,target,ignore=shutil.ignore_patterns('tests','bin','obj'))
    else: shutil.copy2(p,target)
# Preserve the local relay's format hint in the exact pinned Online plugin.
# It is only a format; no headers, credentials, access policy or URL changes.
plugin=dest/'module/Online/plugin.js'
plugin_js=plugin.read_text()
marker='                first.hls_manifest_timeout = json_call.hls_manifest_timeout || json.hls_manifest_timeout;'
assert plugin_js.count(marker)==1
plugin.write_text(plugin_js.replace(marker, marker+'\n                first.node01_media_format = json_call.node01_media_format || json.node01_media_format;'))
config={
    'listen':{'ip':'127.0.0.1','port':19118,'version':True},
    'accsdb':{'enable':True}, # NODE01 authenticates local protected requests with the owned runtime passwd
    'BaseModule':{'LoadModules':['Online','VkMovie','RutubeMovie'],'SkipModules':['Music','SISI','Adult']},
    'chromium':{'enable':False},'firefox':{'enable':False},
    'online':{'spider':False},'openstat':{'enable':False},'lowMemoryMode':True,'DynamicModule':False,
    'VkMovie':{'streamproxy':False},'RutubeMovie':{'streamproxy':False}
}
for name in ['base.conf','init.conf']:
    (dest/name).write_text(json.dumps(config,indent=2)+'\n')
shutil.copy2(license_file,dest/'LICENSE')
shutil.copy2(patch,dest/'dependency.patch')
(dest/'SOURCE.txt').write_text(f'https://github.com/lampac-nextgen/lampac/tree/{revision}\nAGPL-3.0; dependency.patch: YamlDotNet 18.1.2.\nBuild: tools/lampac-compat.sh, tools/package-online.py in NODE01 source.\n')
assert sum(p.stat().st_size for p in dest.rglob('*') if p.is_file())<256*1024*1024
