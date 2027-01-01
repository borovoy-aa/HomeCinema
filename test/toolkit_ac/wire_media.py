"""Only change clip provisioning in the frozen, throwaway test controller."""
from pathlib import Path
import ast,sys
def wire(s):
    needle="        subprocess.run(['ffmpeg','-hide_banner','-loglevel','error','-y','-f','lavfi','-i','testsrc2=size=640x360:rate=15'"
    match=[line for line in s.splitlines() if line.startswith(needle)]
    if len(match)!=1: raise ValueError('baseline ffmpeg recipe not unique')
    text=s.replace(match[0],"""        video=Path(os.environ['NODE01_FIXED_CLIP'])
        if hashlib.sha256(video.read_bytes()).hexdigest()!=os.environ['NODE01_FIXED_SHA']:raise ValueError('fixed clip hash mismatch')""")
    # Optional dedicated 12s diagnostic only; no trace enabled in measured legs.
    k='                start=time.monotonic()'
    if text.count(k)!=1: raise ValueError('unknown trace anchor')
    text=text.replace(k,"""                if i==1 and os.environ.get('NODE01_DIAG_CONFIG'):
                    assert SMOKE
                    subprocess.run(['adb','shell','perfetto','--txt','--background-wait','-c','-','-o','/data/misc/perfetto-traces/node01-ac.pftrace'],input=Path(os.environ['NODE01_DIAG_CONFIG']).read_bytes(),check=True,timeout=25)
                    observed_pid=adb('shell','pidof',native.APP)
                    assert re.fullmatch(r'[1-9][0-9]{0,7}',observed_pid)
                    (OUT/'trace-pid.txt').write_text(observed_pid)
"""+k)
    ast.parse(text)
    return text
if __name__=='__main__':
    p=Path(sys.argv[1]);p.write_text(wire(p.read_text()))
