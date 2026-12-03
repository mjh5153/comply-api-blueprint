# implements: AC-16 (P5b check: end-to-end)
"""Usage: python3 -I ops/p5b/e2e.py <config.json> <user> [--explain] [--runs N]."""
import os
import sys
import time
import uuid
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402

TERMINAL = {"COMPLETED", "FAILED_PERMANENT", "EXPIRED", "CANCELLED"}


def run_scan(cfg, token, context, scope, explain, timeout=300):
    status, accepted, _ = common.api(cfg, "POST", "/v1/scans", token,
                                     {"contextVersionId": context, "scopeVersionId": scope},
                                     {"Idempotency-Key": str(uuid.uuid4())})
    if status != 202:
        return {"accepted": status}
    scan_id = accepted["scanId"]
    deadline = time.monotonic() + timeout
    state = accepted
    while time.monotonic() < deadline:
        _, state, _ = common.api(cfg, "GET", "/v1/scans/%s" % scan_id, token)
        if state and state.get("status") in TERMINAL:
            break
        time.sleep(1)
    result_status, result, _ = common.api(cfg, "GET", "/v1/scans/%s/result" % scan_id, token)
    out = {"scanId": scan_id, "accepted": status, "status": (state or {}).get("status"),
           "acceptedAt": (state or {}).get("acceptedAt"), "completedAt": (state or {}).get("completedAt"),
           "failureCode": (state or {}).get("failureCode"), "catalogVersion": (state or {}).get("catalogVersion"),
           "resultStatus": result_status, "resultKeys": sorted(result.keys()) if isinstance(result, dict) else None}
    if explain:
        post_status, _, _ = common.api(cfg, "POST", "/v1/scans/%s/explanation" % scan_id, token)
        get_status, explanation, _ = common.api(cfg, "GET", "/v1/scans/%s/explanation" % scan_id, token)
        out["explanation"] = {"post": post_status, "get": get_status,
                              "keys": sorted(explanation.keys()) if isinstance(explanation, dict) else None}
    return out


def main():
    cfg = common.load_config(sys.argv[1])
    user = sys.argv[2]
    explain = "--explain" in sys.argv
    runs = int(sys.argv[sys.argv.index("--runs") + 1]) if "--runs" in sys.argv else 1
    token = common.sign_in(cfg, user)
    _, me, _ = common.api(cfg, "GET", "/v1/me", token)
    context = common.new_context(cfg, token)
    results = [run_scan(cfg, token, context, common.new_scope(cfg, token, context), explain) for _ in range(runs)]
    for r in results:
        print(r["scanId"] if "scanId" in r else "-", r["status"] if "status" in r else r["accepted"])
    summary = {"user": user, "runs": runs, "explain": explain, "meStatus": me is not None,
               "results": results, "pass": all(r.get("status") == "COMPLETED" and r.get("resultStatus") == 200
                                               for r in results)}
    common.write_result(cfg, "e2e", summary)


if __name__ == "__main__":
    main()
