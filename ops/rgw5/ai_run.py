# implements: RGW-OPS-01 (RGW-5 tooling)
"""Starts the one approved AI run on one dev draft and records what the API answered.

Usage:
  python3 -I ops/rgw5/ai_run.py <config.json> <draftId>

Signs in as operator-reviewer (a catalog reviewer) and calls POST /v1/admin/catalog-drafts/<draftId>/ai-proposals once,
with no body. The call is synchronous, so it waits up to 300 s. It never retries: a second call would be a second run.
Prints and records the status, the run's state and reason, how many proposals were staged and the elapsed time; never a
token, key or password.
"""
import os
import re
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "p5b"))
import common  # noqa: E402

UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
TIMEOUT_SECONDS = 300


def summarize(draft, status, body, elapsed):
    """The record of one run. It passes only when the API answered 200 with state STAGED and at least one proposal."""
    body = body if isinstance(body, dict) else {}
    proposals = body.get("proposalIds") if isinstance(body.get("proposalIds"), list) else []
    state = body.get("state")
    return {
        "draftId": draft,
        "status": status,
        "runId": body.get("runId"),
        "state": state,
        "reason": body.get("reason"),
        "code": body.get("code"),
        "proposalCount": len(proposals),
        "proposalIds": proposals,
        "elapsedSeconds": round(elapsed, 1),
        "pass": status == 200 and state == "STAGED" and len(proposals) > 0,
    }


def main(argv):
    if len(argv) != 3 or not UUID.match(argv[2]):
        sys.exit(__doc__)
    cfg = common.load_config(argv[1])
    draft = argv[2]
    token = common.sign_in(cfg, "operator-reviewer")
    url = "%s/v1/admin/catalog-drafts/%s/ai-proposals" % (cfg["api"].rstrip("/"), draft)
    status, body, elapsed = common.http("POST", url, None, {"Authorization": "Bearer " + token},
                                        timeout=TIMEOUT_SECONDS)
    result = summarize(draft, status, body, elapsed)
    print("status=%d state=%s reason=%s proposals=%d elapsed=%.1fs pass=%s" % (
        status, result["state"], result["reason"], result["proposalCount"], elapsed, result["pass"]))
    common.write_result(cfg, "ai-run", result)
    return 0 if result["pass"] else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
