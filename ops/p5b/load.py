# implements: AC-16 (P5b check: 25 concurrent scans)
"""Usage: python3 -I ops/p5b/load.py <config.json>. 25 scans across load-01..load-13, started together."""
import datetime
import os
import sys
import threading
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402
import e2e  # noqa: E402

SCANS = 25
TENANTS = 13


def tenant_plan(tenants, scans):
    return [i % tenants for i in range(scans)]


def median(values):
    s = sorted(values)
    n = len(s)
    return s[n // 2] if n % 2 else (s[n // 2 - 1] + s[n // 2]) / 2


def nearest_rank(values, percentile):
    s = sorted(values)
    rank = max(1, -(-percentile * len(s) // 100))
    return s[int(rank) - 1]


def seconds(start, end):
    parse = lambda t: datetime.datetime.fromisoformat(t.replace("Z", "+00:00"))
    return (parse(end) - parse(start)).total_seconds()


def scan_entry(user, run):
    """One result entry. A raised exception becomes a not-completed entry with only its class name."""
    try:
        entry = run()
    except Exception as e:  # noqa: BLE001 - every failure must still leave an entry
        entry = {"accepted": None, "status": "WORKER_ERROR", "error": type(e).__name__}
    entry["user"] = user
    return entry


def main():
    cfg = common.load_config(sys.argv[1])
    users = ["load-%02d" % (i + 1) for i in range(TENANTS)]
    tokens = {u: common.sign_in(cfg, u) for u in users}
    contexts = {u: common.new_context(cfg, tokens[u]) for u in users}
    plan = tenant_plan(TENANTS, SCANS)
    # One scope per scan, made before the barrier: identical scans of one tenant would deduplicate to one scan.
    scopes = [common.new_scope(cfg, tokens[users[plan[i]]], contexts[users[plan[i]]]) for i in range(SCANS)]
    results = [None] * SCANS
    barrier = threading.Barrier(SCANS, timeout=120)

    def worker(i):
        u = users[plan[i]]

        def run():
            barrier.wait()
            return e2e.run_scan(cfg, tokens[u], contexts[u], scopes[i], False)

        results[i] = scan_entry(u, run)

    threads = [threading.Thread(target=worker, args=(i,)) for i in range(SCANS)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    done = [r for r in results if r.get("status") == "COMPLETED" and r.get("acceptedAt") and r.get("completedAt")]
    latencies = [seconds(r["acceptedAt"], r["completedAt"]) for r in done]
    summary = {"scans": SCANS, "tenants": TENANTS, "completed": len(done),
               "statuses": sorted({str(r.get("status", r.get("accepted"))) for r in results}),
               "medianSeconds": median(latencies) if latencies else None,
               "p95Seconds": nearest_rank(latencies, 95) if latencies else None,
               "latencies": latencies, "results": results}
    summary["pass"] = (len(done) == SCANS and summary["medianSeconds"] < 10 and summary["p95Seconds"] < 30)
    print("completed=%d/%d median=%s p95=%s pass=%s" % (len(done), SCANS, summary["medianSeconds"],
                                                         summary["p95Seconds"], summary["pass"]))
    common.write_result(cfg, "load", summary)


if __name__ == "__main__":
    main()
