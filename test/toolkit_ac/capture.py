"""Export an allowlist of synthetic raw timings/resource snapshots, including partial runs."""
import json,re,shutil,sys
from pathlib import Path
src,dest=map(Path,sys.argv[1:3])
leg,mode,rc=sys.argv[3:]
allowed={'remote.jsonl','playback.jsonl','focus.jsonl','tv-resource.jsonl','search-events.jsonl','search-service-proc.jsonl','tv-summary.json','search-summary.json','tv-environment.json','statistics.json','bench-environment.txt','search.log','boot-stages.txt'}
for p in src.rglob('*'):
    if not p.is_file() or p.name not in allowed: continue
    target=dest/p.relative_to(src);target.parent.mkdir(exist_ok=True,parents=True)
    if p.name=='search.log':
        lines=[s for s in p.read_text(errors='replace').splitlines() if re.fullmatch(r'(?:SEARCH|EXTRA) (?:[0-9]+ ){4}(?:PASS|FAIL)',s)]
        target.write_text('\n'.join(lines)+'\n')
    else: shutil.copyfile(p,target)
# Emulator startup raw logs stay temporary. Whitelist invariant event classes
# instead of exporting any arbitrary stderr, serial, endpoint, path or secret.
diagnostics={
 'avd_unknown':r'unknown avd|not a valid avd|could not find.*(?:avd|config)|no avd|cannot find avd|missing.*avd',
 'sdk_missing':r'broken avd system path|android_sdk_root|could not find.*system path|cannot find system image|system image.*not found',
 'kvm_unavailable':r'kvm.*(?:permission denied|not installed|not available|not usable|failed)|hardware acceleration.*required|could not access kvm',
 'disk_space':r'not enough disk space|insufficient disk space|failed to create.*(?:userdata|disk)|no space left on device',
 'userdata':r'userdata.*(?:failed|cannot|error)|failed.*(?:wipe|partition|sdcard)|preparing .*userdata|wipe data|wipe-data',
 'avd_lock':r'another emulator|running multiple emulators|failed to obtain.*lock|could not acquire.*lock',
 'graphics_error':r'(?:failed|cannot|could not).* (?:initialize|create|load).*?(?:egl|vulkan|gfxstream|swiftshader|gpus?)',
 'graphics_started':r'initializing gfxstream backend|selecting vulkan device|graphics backend:|guest gles driver:',
 'crash':r'\bfatal\b|\bpanic\b|\bsegmentation fault\b|\baborted\b|\bassertion.*failed\b|qemu.*abort',
 'ports':r'could not bind|failed to bind|address already in use|failed to open.*socket',
 'adb':r'adb.*(?:error|failed|unable|offline)|unable to connect to adb',
 'system_found':r'found systempath',
 'kernel':r'kernel.*(?:missing|failed|error|cannot)',
 'environment_errors':r'could not load|cannot open shared object file|library.*not found|command not found|no such file or directory',
 'compat':r'checking system compatibility|system requirements to run avd',
 'logging':r'error|warning',
}
observations=[]
for name in ('emulator.log','accel-check.local'):
 p=src/name
 if not p.exists():continue
 for i,line in enumerate(p.read_text(errors='replace').splitlines()):
  labels=[k for k,pat in diagnostics.items() if re.search(pat,line,re.I)]
  if labels:observations.append({'file':name,'line':i+1,'events':labels})
(dest/'boot-diagnostics.json').write_text(json.dumps({'classes':observations[:1500],
 'truncated':max(0,len(observations)-1500),'note':'Only allowlisted status classes; absence of a match proves nothing'},indent=2))
(dest/'leg.json').write_text(json.dumps({'leg':leg,'mode':mode,'rc':int(rc)},indent=2))
