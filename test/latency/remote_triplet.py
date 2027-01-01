"""Balanced A/B/C trial coordinator. Local network namespace with one disposable AVD only.
Timestamps from adb reconnect represent host-daemon transport recovery, not libadb authentication.
"""
import argparse, hashlib, json, os, pathlib, re, statistics, subprocess as sp, sys, time
from remote_compare import get_serial, stats

HERE=pathlib.Path(__file__).resolve().parent
BASE="6f7a59b3ab1a161266c6886a45f1c08f8800a3a6"
INDEP="bf8ff98972111dbf9a067d75a2721cecb2d533e1"


def reconnect(avd,out,n=10):
    devices=[row for row in sp.check_output(["adb","devices"],text=True).splitlines()[1:] if row.strip()]
    if len(devices)!=1 or devices[0].split()!=[avd,"device"] or not re.fullmatch(r"emulator-\d+",avd):
        raise RuntimeError("transport reset requires exactly one local disposable emulator")
    adb=["adb","-s",avd]; rows=[]
    for i in range(n):
        t=time.monotonic_ns()
        msg=sp.check_output(adb+["reconnect"],text=True,timeout=8,stderr=sp.STDOUT).strip()
        if avd not in msg or "reconnect" not in msg.lower():raise RuntimeError("unexpected transport acknowledgement "+msg)
        sp.run(adb+["wait-for-device"],check=True,timeout=15)
        ready=time.monotonic_ns()
        token="node01_fixture_"+str(i)
        observed=sp.check_output(adb+["shell","echo",token],text=True,timeout=6).strip()
        if observed!=token:raise AssertionError("post-reconnect shell proof missing")
        rows.append({"i":i+1,"hostToTransportReadyMs":(ready-t)/1e6,"hostToFreshShellMs":(time.monotonic_ns()-t)/1e6,
                     "transportResponse":msg,"verified":True})
        out.write_text(json.dumps(rows,indent=2))
    return rows


def compare(a):
    avd=get_serial();plan=json.loads(a.spec.read_text())
    if set(plan)!={"A","B","C"} or plan["A"]!=BASE or plan["B"]!=INDEP or not re.fullmatch("[0-9a-f]{40}",plan["C"]):raise ValueError("three pinned SHAs required")
    a.out.mkdir(parents=True,exist_ok=False)
    order=[("A","B","C"),("B","C","A"),("C","A","B")]
    fields=("hostIssueToAckMs","hostIssueToObservedSubmitMs","tvInputEventAgeAtDispatchMs","tvDispatchToFocusMs","tvFocusToSubmitMs",
            "cliPressToShellAckMs","cliColdSetupMs","leaseToAckMs")
    all_rows={x:[] for x in plan};resets={x:[] for x in plan}
    def write():
        report={}
        for k,rs in all_rows.items():
            report[k]={"sha":plan[k],"commands":len(rs),"hostDaemonResets":len(resets[k]),
                "logicalLeaseResets":sum(r["epochStart"] and r["i"]!=1 for r in rs),
                "warm":{f:stats([r[f] for r in rs if r["warm"]]) for f in fields},
                "cold":{f:stats([r[f] for r in rs if not r["warm"]]) for f in fields},
                 "emulatedCompositorObservedUpperMs":stats([r["hostIssueToObservedFocusPixelUpperMs"] for r in rs if "hostIssueToObservedFocusPixelUpperMs" in r]),
                "emulatedCompositorObservedWarmUpperMs":stats([r["hostIssueToObservedFocusPixelUpperMs"] for r in rs if "hostIssueToObservedFocusPixelUpperMs" in r and r["warm"]]),
                "freshShellAfterHostDaemonReset":stats([r["hostToFreshShellMs"] for r in resets[k]])}
        (a.out/"aggregate.json").write_text(json.dumps(report,indent=2))
    try:
        for i,items in enumerate(order):
            for label in items:
                tree=a.trees/label
                if sp.check_output(["git","-C",str(tree),"rev-parse","HEAD"],text=True).strip()!=plan[label]:raise ValueError("checkout drift")
                out=a.out/f"{i+1}-{label}"
                sp.run([sys.executable,str(HERE/"remote_compare.py"),"--checkout",str(tree),"--apk",str(tree/"tv/build/outputs/apk/debug/tv-debug.apk"),
                        "--test-apk",str(a.test_apk),"--out",str(out),"--count",str((334,333,333)[i]),"--reconnect","10","--capture-every","9"],check=True)
                for line in (out/"commands.jsonl").read_text().splitlines():
                    all_rows[label].append(dict(json.loads(line),block=i+1))
                # Separate test; never kick an in-flight input or replay an ambiguous command.
                resets[label].extend(reconnect(avd,out/"transport-reconnects.json"))
                write()
        for label in plan:
            assert len(all_rows[label])==1000 and len(resets[label])==30
            assert sum(x['epochStart'] and x['i']!=1 for x in all_rows[label])==30
    finally:write()


if __name__=="__main__":
    p=argparse.ArgumentParser()
    for arg in ("spec","out","trees","test-apk"):p.add_argument("--"+arg,type=pathlib.Path,required=True)
    compare(p.parse_args())
