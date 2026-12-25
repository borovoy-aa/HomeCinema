#!/usr/bin/env python3
"""Same synthetic idle journey in original and candidate TV APK on one offline emulator.
PSS/RSS are observations, not guaranteed savings or physical TCL measurements."""
import json, os, pathlib, re, statistics, subprocess, time
root=pathlib.Path(__file__).resolve().parents[1]
out=root/'build/tv-hub-emulator'
out.mkdir(parents=True,exist_ok=True)
base=root/'build/tv-memory-baseline.apk'
candidate=root/'tv/build/outputs/apk/debug/tv-debug.apk'
def adb(*args,timeout=30):
    return subprocess.check_output(['adb',*args],timeout=timeout).decode('utf-8',errors='replace').strip()
def shell(*args,timeout=30):return adb('shell',*args,timeout=timeout)
def wait(fn,label,seconds=20):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        try:
            if fn():return
        except (OSError,subprocess.SubprocessError):pass
        time.sleep(.5)
    raise AssertionError(label)
def mem(raw):
    def number(pattern):
        m=re.search(pattern,raw,re.M|re.I)
        return int(m.group(1).replace(',','')) if m else None
    pss=number(r'TOTAL PSS:\s*([\d,]+)')
    if pss is None:pss=number(r'^\s*TOTAL\s+([\d,]+)')
    return {'pssKiB':pss,'rssKiB':number(r'TOTAL RSS:\s*([\d,]+)'),
            'webViews':number(r'WebViews:\s*(\d+)')}
def host():
    return shell('dumpsys','meminfo','dev.hck.tv')
def visible_web():
    data=mem(host())
    return (data['webViews'] or 0)>0 or 'android.webkit.WebView' in shell('dumpsys','activity','top')
def resumed(component):
    text=shell('dumpsys','activity','activities')
    return any(component in row for row in text.splitlines() if 'topResumedActivity' in row or 'mResumedActivity' in row)
def renderer_candidates():
    # Renderer can be an isolated WebView-provider process rather than part of
    # app PSS. Attribute only service blocks that explicitly mention dev.hck.tv.
    services=shell('dumpsys','activity','services')
    owned=set()
    for block in re.split(r'(?=\* ServiceRecord\{)',services):
        if 'dev.hck.tv' not in block or 'SandboxedProcessService' not in block:continue
        m=re.search(r'app=ProcessRecord\{[^\n]*?\b(\d+):',block)
        if m:owned.add(m.group(1))
    try:rows=shell('ps','-A','-o','PID,NAME,ARGS').splitlines()
    except subprocess.CalledProcessError:return []
    observed=[]
    for row in rows[1:]:
        if not re.search(r'sandboxed.process|SandboxedProcessService',row,re.I):continue
        fields=row.split(None,2)
        if len(fields)<2 or not fields[0].isdigit():continue
        pid=fields[0]
        try:data=mem(shell('dumpsys','meminfo',pid))
        except subprocess.SubprocessError:continue
        observed.append({'pid':int(pid),'attributedToNode01':pid in owned,**data})
    return observed
def sample(case,phase):
    observations=[]
    for i in range(3):
        raw=host();(out/f'memory-{case}-{phase}-{i}.txt').write_text(raw,encoding='utf-8')
        observations.append({'host':mem(raw),'rendererCandidates':renderer_candidates()})
        time.sleep(.6)
    values=[x['host']['pssKiB'] for x in observations if x['host']['pssKiB'] is not None]
    summary={'hostPssMedianKiB':statistics.median(values) if values else None,
             'hostPssMaxSampleKiB':max(values) if values else None,'observations':observations}
    print('TV memory observation',case,phase,summary['hostPssMedianKiB'],'KiB median app PSS; renderer separate')
    return summary
def run(case,apk):
    adb('install','-r','-t',str(apk),timeout=60)
    shell('am','force-stop','dev.hck.tv')
    assert shell('pm','clear','dev.hck.tv')=='Success'
    shell('am','start','-W','-n','dev.hck.tv/.TvHome')
    wait(lambda:resumed('TvHome'),'Hub not foreground')
    time.sleep(1.5);result={'hub':sample(case,'hub')}
    start=time.monotonic();shell('am','start','-W','-n','dev.hck.tv/.Cinema')
    wait(lambda:resumed('Cinema') and visible_web(),'Cinema real WebView was not observed',30)
    result['openToWebViewMs']=round((time.monotonic()-start)*1000)
    time.sleep(2);result['cinema']=sample(case,'cinema')
    shell('input','keyevent','3')
    wait(lambda:not resumed('dev.hck.tv/'),'Cinema did not stop on Home')
    time.sleep(2)
    try: result['trimCommandResult']=shell('am','send-trim-memory','dev.hck.tv','HIDDEN')
    except subprocess.CalledProcessError as e:result['trimCommandResult']='HIDDEN command unavailable: '+str(e.returncode)
    time.sleep(2);result['background']=sample(case,'background')
    start=time.monotonic();shell('am','start','-W','-n','dev.hck.tv/.Cinema')
    wait(lambda:resumed('Cinema') and visible_web(),'Reopened Cinema real WebView not observed',30)
    result['reopenToWebViewMs']=round((time.monotonic()-start)*1000)
    time.sleep(2);result['reopened']=sample(case,'reopened')
    shell('am','force-stop','dev.hck.tv')
    return result
assert base.is_file() and candidate.is_file()
wait(lambda:shell('getprop','sys.boot_completed')=='1','emulator boot timeout',180)
shell('input','keyevent','82')
shell('wm','size','1920x1080');shell('wm','density','320')
report={'method':'3 samples per phase, same emulator, no forced GC or external data; renderer candidates separately observed, only attributed service links flagged',
        'memoryInfo':shell('cat','/proc/meminfo').splitlines()[:3],
        'emulatorKind':os.environ.get('NODE01_EMULATOR_KIND','unknown'),
        'baselineCommit':'be62f94c7b5175a09bd7bd9838c8662f64c416a0'}
try:
    report['baseline']=run('baseline',base)
    report['candidate']=run('candidate',candidate)
finally:
    (out/'memory-comparison.json').write_text(json.dumps(report,indent=2),encoding='utf-8')
    shell('am','force-stop','dev.hck.tv')
    shell('pm','clear','dev.hck.tv')
    shell('wm','size','reset');shell('wm','density','reset')
print('TV memory comparison complete: sampled host PSS/RSS and separately listed renderer candidates, no claimed physical-device delta')
