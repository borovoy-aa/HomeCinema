import sys,tempfile
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"tools"))
from diagnostics import parse,label
with tempfile.TemporaryDirectory() as d:
    p=Path(d)/"fixture.txt"
    p.write_text("NODE01 diagnostics v1\nMethods: start, stop\n[PHONE]\n1000\t1000000\tphone.method\t1\t0\t0\n[TV]\n1\t2000\t1100\t1100000\ttv.playquality\t1920\t1080\t0\nmalformed\n")
    rows,bad,legend=parse(p)
    assert len(rows)==2 and bad==1
    assert label(rows[0],legend)=="start" and label(rows[1],legend)=="1920x1080"
print("Diagnostic timeline parser: phone/TV timestamps, labels, invalid lines")
