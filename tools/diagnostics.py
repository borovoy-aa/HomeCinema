#!/usr/bin/env python3
"""Read a NODE01 v1 diagnostic export locally; never fetch or transmit anything."""
from __future__ import annotations
import argparse
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path
import re

MAX_BYTES = 2 * 1024 * 1024

def parse(path: Path):
    if path.stat().st_size > MAX_BYTES:
        raise ValueError("NODE01 export exceeds the expected bounded size")
    rows, bad = [], 0
    section = None
    legends = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        if line in ("[PHONE]", "[TV]"):
            section = line
            continue
        if section is None:
            k, sep, value = line.partition(": ")
            if sep and k in {"Methods","Hub events","ADB","Parser","Online","Actions"}:
                legends[k] = [v.strip() for v in value.split(",")]
            continue
        if not line or line.startswith("No TV events"):
            continue
        fields=line.split("\t")
        try:
            if section=="[PHONE]" and len(fields)==6:
                ts, seq, code, a,b,c=fields
                origin="phone";received=int(ts)
            elif section=="[TV]" and len(fields)==8:
                slot, rx, ts, seq, code,a,b,c=fields
                origin=f"tv-{int(slot)}";received=int(rx)
            else:
                raise ValueError()
            if not re.fullmatch(r"(?:phone|tv|journal)\.[a-z_]+",code):
                raise ValueError()
            row={"source":origin,"ts":int(ts),"seq":int(seq),"received":received,"code":code,"a":int(a),"b":int(b),"c":int(c)}
            if not 0<row["ts"]<4_000_000_000_000 or not 0<received<4_000_000_000_000:
                raise ValueError()
            rows.append(row)
        except (ValueError, OverflowError):
            bad+=1
    return sorted(rows,key=lambda r:(r["ts"],r["source"],r["seq"])),bad,legends

def label(r, legends):
    group={"phone.method":"Methods","phone.ok":"Methods","phone.error":"Methods","phone.service":"Hub events","phone.adb":"ADB","phone.parser":"Parser","phone.online":"Online","phone.action":"Actions"}.get(r["code"])
    a=r["a"]
    if group and 0<a<=len(legends.get(group,[])):
        return legends[group][a-1]
    if r["code"]=="phone.search_result":
        outcomes=["success","parser unavailable","no enabled sources","busy","upstream timeout","search API error","partial","local source-list timeout","local source-list API error","indexers temporarily blocked","expired route restored; repeat search","route pending; search not sent","local API access denied","malformed API response"]
        return f'{outcomes[a] if 0<=a<len(outcomes) else "unknown"}; results={r["b"] if r["b"]>=0 else "unknown"}; {r["c"]}ms'
    if r["code"]=="phone.doh_test":
        provider={1:"Cloudflare",2:"Google"}
        outcome={1:"A answer",2:"no A answer",3:"HTTP error",4:"transport error",5:"malformed",6:"unavailable"}
        return f'DoH {provider.get(a,"unknown")}: {outcome.get(r["b"],"unknown")}; detail={r["c"]}'
    if r["code"]=="phone.p2p_test":
        labels={0:"current",1:"A (user label)",2:"B (user label)"}
        outcomes={1:"no active torrent",2:"multiple torrents",3:"complete",4:"changed",5:"unavailable",6:"API error",7:"interrupted"}
        return f'P2P test {labels.get(a,"unknown")}; {outcomes.get(r["b"],"unknown")}; {r["c"]}ms'
    if r["code"]=="phone.p2p_transfer":
        return f'P2P useful data {a} KiB; {r["b"]}ms; active peers={r["c"]}'
    if r["code"]=="phone.net_doctor":
        if a==0:
            policy={1:"plain default DNS",2:"no default",3:"VPN unverified",4:"private DNS",5:"system proxy",6:"no compatible DNS",7:"unknown",8:"changed"}
            return f'Guest policy: {policy.get(r["b"], "unknown")}; network flags={r["c"]}'
        stages={1:"Android DNS",2:"Android HTTPS",3:"Linux DNS",4:"Linux HTTPS",5:"Linux IPv4 HTTPS",6:"Linux IPv6 HTTPS",7:"Android independent HTTPS",8:"Linux independent HTTPS",9:"Linux direct comparison",10:"Linux local SOCKS5 comparison"}
        reasons={1:"success",2:"unavailable",3:"DNS",4:"connect",5:"timeout",6:"TLS",7:"HTTP non-success",8:"other",9:"changed",10:"busy",11:"SOCKS5 handshake failure"}
        if a in (4,5,6,8,9,10) and r["b"] in (5,8):
            checkpoint={0:"unknown",1:"DNS",2:"TCP",3:"TLS",4:"HTTP started"}
            if a==10:
                checkpoint[1]="unknown"
                checkpoint[2]="TCP to local SOCKS5"
            return f'{stages[a]}: {reasons[r["b"]]}; completed checkpoint={checkpoint.get(r["c"],"unknown")}'
        if a in (5,6) and r["b"]==2 and r["c"]==7:
            return f'{stages[a]}: unavailable; Alpine DNS family not observed'
        return f'{stages.get(a,"unknown")}: {reasons.get(r["b"],"unknown")}; detail={r["c"]}'
    if r["code"]=="phone.search_groups":
        return f'API groups {r["b"]}/{a}; timed out={r["c"]}; failed/busy={a-r["b"]-r["c"]}'
    if r["code"] in ("phone.search_trace","tv.search_trace"):
        return f'Search trace {a}; phase={r["b"]}; {r["c"]}ms'
    if r["code"]=="phone.search_http":
        return f'API group {a}; HTTP {r["b"] or "no response"}; {r["c"]}ms'
    if r["code"]=="phone.search_projection":
        field={1:"input",2:"unique inline",3:"unique converted",4:"duplicates",5:"invalid",6:"failed",7:"skipped",8:"resolution attempts"}
        return f'Search trace {a}; {field.get(r["b"],"unknown field")}={r["c"]}'
    if r["code"]=="phone.search_health":
        return f'Indexer health: enabled={a}, blocked={r["b"] if r["b"]>=0 else "unknown"}, stage={r["c"]}'
    if r["code"] in ("phone.online_request","tv.request"):
        routes=["search","online.js","events","lifeevents","externalids","withsearch","VK Video","Rutube","Rutube play","unknown","LAN test"]
        return f'{routes[a-1]} {r["b"]}ms status={r["c"]}' if 0<a<=len(routes) else ""
    if r["code"]=="tv.lan_test":
        if a==8*1024*1024 and r["b"]>0:
            return f'LAN {a*8/(r["b"]*1000):.1f} Mbps, body {r["b"]}ms, setup {r["c"]}ms'
        return "invalid LAN test"
    if r["code"]=="phone.panel_command":
        names={1:"start online",2:"stop online",3:"retry parser",4:"retry torrent",5:"restart online",6:"restart parser",7:"restart torrent",8:"autoboot on",9:"autoboot off",10:"Rust metrics on",11:"Rust metrics off",12:"Rust torrent metadata on",13:"Rust torrent metadata off",14:"Health Guard on",15:"Health Guard off"}
        return f'panel {names.get(a,"unknown")}, accepted={r["b"]}'
    if r["code"]=="phone.tv_toolbox":
        return f'TV Toolbox: action={a}, success={r["b"]}'
    if r["code"]=="phone.health_guard":
        return f'Health Guard warning mask={a}, critical mask={r["b"]}, known mask={r["c"]}'
    if r["code"]=="phone.test_mark":
        return f'test {"start" if a==1 else "end" if a==2 else "unknown"}, service mask={r["b"]}, fresh TVs={r["c"]}'
    if r["code"]=="phone.content_attempt":
        stage={1:"start",2:"player reports frames",3:"decoded only",4:"failed",5:"unverified",6:"cancelled"}.get(r["b"],"unknown")
        return f'Online player attempt {a}; {stage}; {r["c"]}ms'
    if r["code"]=="phone.content_stages":
        return f'Online attempt {a}; manifest={bool(r["b"]&1)}, playlist={bool(r["b"]&2)}, fragment={bool(r["b"]&4)}, matched media={bool(r["b"]&8)}, format={r["c"]}'
    if r["code"]=="phone.content_size":
        return f'Online attempt {a}; player observed {r["b"]}x{r["c"]}'
    if r["code"]=="phone.content_error":
        return f'Online attempt {a}; reason={r["b"]}, HTTP={r["c"]}'
    if r["code"]=="phone.diag_attempt":
        stage={1:"start",2:"presented",3:"decoded",4:"failed",5:"unverified",6:"cancelled"}.get(r["b"],"unknown")
        return f'Local sample {a}; {stage}; {r["c"]}ms'
    if r["code"] in ("phone.diag_playback","tv.diag_playback"):
        status={1:"presented frames",2:"decoded frames and advancing clock",3:"player failed",4:"not proven",5:"cancelled"}.get(r["b"],"unknown")
        return f'Local synthetic playback: {a}p, {status}, {r["c"]} observed frames'
    if r["code"] in ("phone.diag_media","tv.diag_media"):
        return f'local silent test {a}p {r["b"]}ms status={r["c"]}'
    if r["code"]=="tv.buffer":
        reason={1:"startup",2:"waiting",3:"seek"}.get(a,"unknown")
        phase={1:"begin",2:"playing",3:"cancelled"}.get(r["c"],"unknown")
        return f'{reason} {phase}: {r["b"]}ms'
    if r["code"]=="tv.quality_requested":
        return f'requested {a}p' if a else 'requested unknown'
    if r["code"]=="tv.player_phase":
        return {1:"create",2:"start",3:"ready",4:"destroy",5:"external player (quality unknown)"}.get(a,"")
    if r["code"] in ("tv.hls_error","tv.hls_stage"):
        flags=r["c"]
        stage=({1:"manifest load",2:"manifest timeout",3:"manifest parse/codec",4:"playlist load",5:"playlist timeout",6:"fragment load",7:"fragment timeout",8:"key/protection",9:"buffer",10:"media decode",11:"other"} if r["code"]=="tv.hls_error" else {1:"manifest loaded",2:"playlist loaded",3:"fragment loaded"}).get(a,"unknown")
        return f'HLS {stage}; HTTP {r["b"] or "unreported"}; fatal={bool(flags&1)}, cross-origin={bool(flags&2)}, parser={bool(flags&4)}'
    if r["code"]=="tv.play_route":
        engine={1:"HTML media",2:"HLS.js",3:"HLS parser/native",4:"DASH",5:"MPEG TS",6:"embedded"}.get(a,"unknown")
        fmt={0:"unknown",1:"direct",2:"HLS",3:"DASH"}.get(r["b"],"unknown")
        flags=r["c"]
        return f'{engine}, format={fmt}, cross-origin={bool(flags&1)}, HTTPS={bool(flags&2)}, headers supplied={bool(flags&4)}, online={bool(flags&8)}, format hint={bool(flags&16)}, invalid URL={bool(flags&32)}'
    if r["code"]=="tv.media_error":
        reason={0:"unreported",1:"CORS/access",2:"TLS/security",3:"network",4:"codec/decode",5:"unsupported format"}.get(r["b"],"unknown")
        return f'HTML media error {a}, browser reason={reason}'
    if r["code"]=="tv.media_console":
        return f'WebView media console: '+{1:"CORS/access",2:"TLS/security",3:"network",4:"unsupported/decoder"}.get(a,"unknown")
    if r["code"]=="tv.media_http":
        flags=r["c"]
        return f'media {"network error" if flags&4 else "HTTP"} {a}, request kind={r["b"]}, cross-origin={bool(flags&1)}, HTTPS={bool(flags&2)}'
    if r["code"]=="tv.playquality":
        return f'{a}x{r["b"]}'
    if r["code"]=="tv.media":
        seq="loadstart loadedmetadata play playing pause waiting stalled seeking seeked ended error resize".split()
        if 0<a<=len(seq):
            return f'{seq[a-1]} at {r["b"]}s, error={r["c"]}'
    if r["code"] in ("phone.torr_load","phone.parser_load","phone.online_load"):
        name={"phone.torr_load":"TorrServer","phone.parser_load":"Prowlarr","phone.online_load":"Lampac"}[r["code"]]
        rss=f"{a} MiB RSS" if a>=0 else "RSS unavailable"
        cpu=f"{r['b']}% CPU" if r["b"]>=0 else "CPU unavailable"
        count=str(r["c"]) if r["c"]>=0 else "unknown"
        return f"{name}: {rss}, {cpu}, {count} observed group processes"
    if r["code"]=="phone.metrics_memory":
        rss = f"{a} MiB RSS (shared pages counted repeatedly)" if a >= 0 else "RSS unavailable"
        count = str(r["b"]) if r["b"] >= 0 else "unknown"
        low = {0:"no",1:"yes"}.get(r["c"],"unknown")
        return f"{rss}, {count} visible same-UID processes, Android low memory={low}"
    if r["code"]=="phone.network":
        names=["active","HTTPS","TorrServer","Prowlarr","Lampac"]
        return ", ".join(f"{name}={'yes' if a&(1<<i) else 'no'}" for i,name in enumerate(names))
    return ""

def main():
    p=argparse.ArgumentParser()
    p.add_argument("export",type=Path)
    p.add_argument("--tail",type=int,default=1000,help="number of timeline events to print")
    args=p.parse_args()
    rows,bad,legends=parse(args.export)
    print("Sources:",dict(Counter(r["source"] for r in rows)),f"| ignored malformed rows: {bad}")
    errors=[r for r in rows if r["code"].endswith(("error","crash")) or r["code"] in ("tv.request","phone.online_request","phone.diag_media","tv.diag_media") and r["c"]!=200 or r["code"]=="phone.search" and r["a"]!=200 or r["code"]=="tv.media" and r["a"] in (6,7,11)]
    print("Error and buffering markers:",dict(Counter(r["code"] for r in errors)))
    if not any(r["source"].startswith("tv-") for r in rows):
        print("No TV events received: establish pairing/sync before interpreting TV behavior.")
    for r in rows[-args.tail:] if args.tail>0 else []:
        t=datetime.fromtimestamp(r["ts"]/1000,tz=timezone.utc).isoformat(timespec="milliseconds")
        print(f'{t} {r["source"]:7} {r["code"]:21} {r["a"]:8} {r["b"]:8} {r["c"]:8} {label(r,legends)}')
    if any(r["source"].startswith("tv-") and abs(r["received"]-r["ts"])>120000 for r in rows):
        print("Some TV events arrived >2 minutes later than their device timestamps (offline buffering or clock difference).")

if __name__=="__main__":
    main()
