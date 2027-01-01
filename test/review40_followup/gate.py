"""Contract assertions for one repetition of the follow-up audit of NODE01 40.

Candidate mode is the CI gate. Baseline mode exists only to reproduce five
known defects against unchanged product sources. Transport GET retries belong
to the runtime and are observed (not required) except for held 503 requests.
"""
import argparse
import json
from pathlib import Path

def check(ok, case):
    if not ok:
        raise ValueError(f"Failed follow-up criterion: {case}")

def indexed(rows, kind, expected):
    got = {}
    for words in rows:
        if words[0] != kind:
            continue
        name = words[1]
        check(name not in got, (kind, "duplicate case", name))
        got[name] = dict(t.split("=", 1) for t in words[2:])
    check(set(got) == set(expected), (kind, set(got) ^ set(expected)))
    return got

def run(host, browser, baseline):
    data = [s.split() for s in host.read_text().splitlines() if s.strip()]
    check(len(data) == 69, "host observation count")
    labels = [dict(t.split("=",1) for t in w[1:]) for w in data if w[0] == "file"]
    pairs = {(l,i) for l in (64,240,246,247,248,249,250,251,252,254,255,256) for i in (0,1,10000)}
    check(len(labels)==36 and {(int(s['length']),int(s['id'])) for s in labels}==pairs, "file cases")
    rejected = 0
    for s in labels:
        n,i=int(s["length"]),int(s["id"])
        count=1 if i==0 else 2
        check(s["state"]=="files_ready" and int(s["shown"])==count, f"list {s}")
        bad = sum(n+len(f" · № {j}")>256 for j in (i,i+1)) if baseline and i else 0
        check(int(s["rejected"]) == bad, f"constructor {s}")
        check(baseline or int(s["title"])<=256, f"label bound {s}")
        rejected += bool(bad)
    check(rejected==(14 if baseline else 0), "reject count")
    expected = {"after":"source_status_unconfirmed","download":"links_unavailable",
        "429":"local_rate_limit","503":"local_service_unavailable","pause":"pause_unknown",
        "auth":"parser_auth","empty":"empty","ready":"ready","bad":"parser_malformed"}
    cmp=indexed(data,"compare",expected)
    for k,outcome in expected.items():
        sample = "answered" if outcome in ("empty","ready") else "unknown" if baseline and k in ("after","download","429","503","pause") else outcome
        check(cmp[k]=={"available":"true","original":outcome,"sample":sample}, f"phone/TV comparison {k}: {cmp[k]}")
    names=("empty","ordinary","conflict","resolveConflict","resolveBadMagnet","resolveBadBody","resolveClosed","resolveGood","unrelated","blankTitle","unsupported","limit63","limit64","limit65","limit512","limit513")
    e=indexed(data,"edge",names)
    closed="malformed" if baseline else "transport"
    for k in ("conflict","resolveConflict","resolveBadMagnet"):
        s=e[k]
        check((s["phone"],s["rows"],s["conflict"],s["stage"],s["reason"]) ==
              (("empty","0","1","null","null") if baseline else ("identity_conflict","0","1","link","identity_conflict")), (k,s))
    for k in ("empty","unrelated","unsupported"):
        check(e[k]["phone"]=="empty" and e[k]["rows"]=="0" and e[k]["reason"]=="null", (k,e[k]))
    for k in ("ordinary","resolveGood"):
        check(e[k]["phone"]=="ready" and e[k]["rows"]=="1", k)
    for k,reason in (("resolveBadBody","malformed"),("resolveClosed",closed)):
        check(e[k]["phone"]=="links_unavailable" and e[k]["rows"]=="0" and e[k]["reason"]==reason,(k,e[k]))
    # Gateway raw rows and final selectable rows need not have identical counts.
    check(e["blankTitle"]["phone"]=="empty" and e["blankTitle"]["rows"]=="1","blank title")
    for n in (63,64,65,512,513):
        s=e[f"limit{n}"];check(s["input"]==s["rows"]==str(n) and s["phone"]=="ready",("limits",n))
    t=indexed(data,"transport",("close","cut","bad","404","503","clean","mixed","failThenGood"))
    for k,reason in (("close",closed),("cut",closed),("bad","malformed"),("404","not_found")):
        s=t[k];check(s["reason"]==reason and s["stage"]=="link" and s["phone"]=="links_unavailable" and s["rows"]=="0",(k,s))
    check((t["503"]["retry"],t["503"]["GET"],t["503"]["attempted"],t["503"]["phone"])==("120","1","1","local_service_unavailable"), t["503"])
    check((t["clean"]["rows"],t["mixed"]["rows"],t["mixed"]["reason"])==("4","2","not_found"),"good and bad sources independent")
    for k in ("close","cut","failThenGood"):
        check(t[k]["unique"]==t[k]["attempted"]=="4" and int(t[k]["GET"])>=4,(k,t[k]))
    events=[json.loads(s) for s in browser.read_text().splitlines() if s.strip()]
    ui={r["mode"]:r for r in events}
    check(len(events)==4 and set(ui)=={"zero","issue","more","one"},"browser observation count")
    for k,obs in ui.items():
        check(obs["requests"]["search"]==1 and obs["requests"]["more"]==0,(k,"search is not repeated"))
    for k in ("issue","more"):
        body=ui[k]["body"]
        check("Сервис временно недоступен" in body and ("По вашему фильтру" in body)==baseline,(k,"failure notice"))
    check("ничего не найдено" in ui["zero"]["body"] and "Fixture video 1" in ui["one"]["body"],"real empty vs retained result")
    check(baseline or ("Назад" in ui["issue"]["body"] and "Проверить ещё" in ui["more"]["body"]),"next action")
    print(f"{'REPRODUCED BASELINE' if baseline else 'CANDIDATE PASS'}: 69 host + 4 browser observations; rejected label cases {rejected}/36; unknown comparison reasons {sum(x['sample']=='unknown' for x in cmp.values())}/9; conflict={e['conflict']['phone']}; close/cut={t['close']['reason']}/{t['cut']['reason']}.")
    print("Physical host GETs by mode (not Android):", {k:(v["attempted"],v["GET"]) for k,v in t.items()})

if __name__=="__main__":
    p=argparse.ArgumentParser()
    p.add_argument("host",type=Path);p.add_argument("browser",type=Path)
    p.add_argument("--baseline",action="store_true",help="Reproduce defects on unchanged product only")
    v=p.parse_args();run(v.host,v.browser,v.baseline)
