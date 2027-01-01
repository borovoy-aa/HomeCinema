"""TV latency matrix: pure scheduling and evidence rules, host unit tested."""
import math
import statistics

HEIGHTS=(360,720,1080,2160)
ROTATIONS=('ABC','BCA','CAB','CBA','BAC','ACB')

def blocks(n=10):
    if not 1 <= n <= 10:
        raise ValueError('expected 1..10 rounds')
    for block in range(n):
        for version in ROTATIONS[block%len(ROTATIONS)]:
            yield block,version,[(i<3, HEIGHTS[(block*5+i)%4]) for i in range(5)]

def distribution(values):
    """Never present the largest of a handful of samples as a stable tail."""
    x=sorted(values)
    if not x: return {'n':0}
    return {'n':len(x),'p50':statistics.median(x),'p95':x[math.ceil(len(x)*.95)-1] if len(x)>=20 else None,
            'p99':x[math.ceil(len(x)*.99)-1] if len(x)>=100 else None,
            'min':x[0],'max':x[-1],'mad':statistics.median(abs(v-statistics.median(x)) for v in x)}

def markers(im):
    """Strong paired cyan and magenta at separate positions, in synthetic video only."""
    im=im.convert("RGB"); w,h=im.size
    # All four fixtures are 16:9. Account for black bars on a different aspect ratio.
    vw=min(w,h*16/9); vh=vw*9/16; left=(w-vw)/2; top=(h-vh)/2
    for fx,cyan in ((.23,True),(.76,False)):
        ok=0
        for dx in (-.025,0,.025):
            for dy in (-.02,0,.02):
                r,g,b=im.getpixel((int(left+(fx+dx)*vw),int(top+(.28+dy)*vh)))
                ok+=((min(g,b)-r>80) if cyan else (min(r,b)-g>80))
        if ok<8: return False
    return True

def parse_gfx(raw):
    """Retain per-frame stages; do not average percentiles of windows or call UI frames video FPS."""
    import re,csv,io
    rows=[]
    for win in re.split(r"^Window: ",raw,flags=re.M)[1:]:
        if 'TvPlayback' not in win.splitlines()[0] or '---PROFILEDATA---' not in win: continue
        for r in csv.DictReader(io.StringIO(win.split('---PROFILEDATA---')[1].strip())):
            def value(k):
                try:return int(r[k])
                except (KeyError,TypeError,ValueError): return None
            if value('Flags')!=0: continue
            begin=value('IntendedVsync'); end=value('FrameCompleted')
            if not begin or not end or not begin<=end<2**62: continue
            def delta(a,b):
                x,y=value(a),value(b)
                return (y-x)/1e6 if x and y and x<=y<2**62 else None
            rows.append(dict(ts=begin,frameMs=(end-begin)/1e6,
                             vsyncToDrawMs=delta('IntendedVsync','DrawStart'),
                             drawToSyncQueuedMs=delta('DrawStart','SyncQueued'),
                             swapToCompleteMs=delta('SwapBuffers','FrameCompleted'),
                             intendedToVsyncMs=delta('IntendedVsync','Vsync')))
    return rows
