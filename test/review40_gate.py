"""Fail closed on each observation of the original independent test, not just output stability."""
import sys
from pathlib import Path


def main(suite, filename):
    expected = {"inlineGood", "inlineConflictM", "inlineConflictD", "redirectGood",
                "redirectConflict", "download429", "download503"}
    lines = Path(filename).read_text(encoding="utf-8").splitlines()
    rows = {}
    for line in lines:
        fields = line.split()
        name = fields[0]
        if "requestMore" in fields:
            if "total=1" not in fields:
                raise ValueError(f"{name}: sent a request during Retry-After")
            continue
        if name not in expected or name in rows:
            raise ValueError(f"unrecognised or repeated observation {name}")
        rows[name] = dict(t.split("=", 1) for t in fields[1:] if "=" in t)
    if set(rows) != expected or suite not in {"Extra40", "Retained40"}:
        raise ValueError("missing observations or unknown entry point")
    for name in sorted(expected):
        r = rows[name]
        if name.endswith("Good"):
            ok = r["chosen"] == "A" and r["tracker"] == "true" and r["rows"] == "1"
        elif "Conflict" in name:
            ok = r["chosen"] == "none" and r["rows"] == r["inline"] == "0"
        else:
            ok = r["downloads"] == "1" and r["chosen"] == "none" and r["partial"] == "true"
            if suite == "Retained40":
                ok = ok and r["retry"].isdigit() and 0 < int(r["retry"]) <= 120 and r["failed"] == "1" and r["skipped"] == "4"
        if not ok:
            raise ValueError(f"{suite}/{name} failed: {r}")
    print(f"{suite}: 7/7 independent acceptance scenarios passed")


if __name__ == "__main__":
    main(*sys.argv[1:])
