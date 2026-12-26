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
assert "RSS unavailable" in label({"code":"phone.metrics_memory","a":-1,"b":0,"c":-1},{})
assert "450 MiB RSS" in label({"code":"phone.metrics_memory","a":450,"b":4,"c":0},{})
assert "Lampac: 400 MiB RSS, 7% CPU, 3 observed" in label({"code":"phone.online_load","a":400,"b":7,"c":3},{})
assert "CPU unavailable" in label({"code":"phone.torr_load","a":-1,"b":-1,"c":-1},{})
assert "335.5 Mbps" in label({"code":"tv.lan_test","a":8388608,"b":200,"c":10},{})
assert "test start" in label({"code":"phone.test_mark","a":1,"b":7,"c":2},{})
assert "completed checkpoint=TCP" in label({"code":"phone.net_doctor","a":8,"b":5,"c":2},{})
assert "Alpine DNS family not observed" in label({"code":"phone.net_doctor","a":6,"b":2,"c":7},{})
assert "Android independent HTTPS" in label({"code":"phone.net_doctor","a":7,"b":1,"c":204},{})
assert "TCP to local SOCKS5" in label({"code":"phone.net_doctor","a":10,"b":5,"c":2},{})
assert "SOCKS5 handshake failure" in label({"code":"phone.net_doctor","a":10,"b":11,"c":0},{})
assert "P2P test A" in label({"code":"phone.p2p_test","a":1,"b":3,"c":3000},{})
assert "active peers=2" in label({"code":"phone.p2p_transfer","a":100,"b":3000,"c":2},{})
print("Diagnostic timeline parser: phone/TV timestamps, labels, invalid lines")

assert "presented frames" in label({"code":"tv.diag_playback","a":1080,"b":1,"c":3},{})
