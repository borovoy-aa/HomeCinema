"""Synthetic gate unit tests only; no application/runtime measurements."""
import copy
from summarize import overlap

def events(n=100,spacing=45,start=0):
    out=[]
    for i in range(1,n+1):
        a=start+(i-1)*spacing
        out.extend([{'phase':'SEARCH','seq':i,'kind':'begin','mono':a,'result':None},
                    {'phase':'SEARCH','seq':i,'kind':'end','mono':a+1,'result':'PASS'}])
    return out

def playback(start=10,spacing=80,wall=75,position=75):
    out=[]
    for i in range(1,51):
        a=start+(i-1)*spacing;b=a+wall
        out.append({'cycle':i,'activeStartMono':a,'activeEndMono':b,'positionAdvancedSeconds':position,'activeSeconds':min(wall,position),
                    'reports':[['playing',3000,105000,360,1,''],['playing',3000+position*1000,105000,360,1,''],['ended',3000+position*1000,105000,360,1,'']],
                    'reportMono':[a,b,b+.1],'ranges':[[0,1023]]})
    return out

def rejects(p,e):
    try:overlap(p,e)
    except AssertionError:return
    raise AssertionError('Invalid overlap accepted')

p=playback();e=events();r=overlap(p,e)
assert r['positionConfirmedOverlapLowerBoundSeconds']==3750
assert r['searchMaxInterOperationGapSeconds']==44
rejects(playback(start=1000),e) # enough separate duration, not enough overlap
rejects(p,events(start=600)) # late search starts
rejects(p,events(spacing=90)) # actual search continuity broken
rejects(playback(spacing=200),e) # breaks between playback cycles
rejects(p,e[:-1]) # incomplete event pair
wrong=copy.deepcopy(p);wrong[0]['positionAdvancedSeconds']=74;rejects(wrong,e)
wrong=copy.deepcopy(p);wrong[0]['reports'][1][4]=0;rejects(wrong,e)
# Stall time is not counted as active: 85s wall, 75s position.
r=overlap(playback(spacing=87,wall=85,position=75),e)
assert r['positionConfirmedOverlapLowerBoundSeconds']==3750
print('Synthetic overlap gate checks PASS (10 assertions, no runtime evidence)')
