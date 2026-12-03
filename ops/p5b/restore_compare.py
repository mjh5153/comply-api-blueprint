# implements: DATA-43 (P5b check: restore drill comparison)
"""Usage: python3 -I ops/p5b/restore_compare.py <config.json> <source counts file> <clone counts file> <T, ISO UTC>
The two files hold the comply-db-bootstrap `counts` output, copied from Cloud Logging."""
import datetime
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402


def parse(text):
    rows = {}
    for line in text.splitlines():
        parts = line.strip().split("|")
        if len(parts) == 4 and parts[0] in ("count", "checksum", "latest"):
            rows["|".join(parts[:3])] = parts[3]
    return rows


def _time(value):
    return datetime.datetime.fromisoformat(value.replace("Z", "+00:00"))


def compare(source, clone, target):
    keys = sorted(set(source) | set(clone))
    differences = [k for k in keys if source.get(k) != clone.get(k)]
    latest = [_time(v) for k, v in clone.items() if k.startswith("latest|") and v != "-"]
    rpo = (_time(target) - max(latest)).total_seconds() if latest else None
    return {"rows": len(keys), "equal": not differences, "differences": differences, "rpoSeconds": rpo}


def passes(report):
    rpo = report["rpoSeconds"]
    return bool(report["equal"]) and rpo is not None and 0 <= rpo <= 300


def main():
    cfg = common.load_config(sys.argv[1])
    with open(sys.argv[2], encoding="utf-8") as f:
        source = parse(f.read())
    with open(sys.argv[3], encoding="utf-8") as f:
        clone = parse(f.read())
    report = compare(source, clone, sys.argv[4])
    report["pass"] = passes(report)
    print("rows=%d equal=%s rpoSeconds=%s pass=%s" % (report["rows"], report["equal"], report["rpoSeconds"],
                                                     report["pass"]))
    common.write_result(cfg, "restore-compare", report)


if __name__ == "__main__":
    main()
