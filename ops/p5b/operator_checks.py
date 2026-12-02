# implements: SEC-01, SEC-04, SCAN-23 (P5b checks: operator tenant, wrong audience, publication)
"""Usage:
  python3 -I ops/p5b/operator_checks.py <config.json> derived-state
  python3 -I ops/p5b/operator_checks.py <config.json> publish <draftId>
  <token on stdin> | python3 -I ops/p5b/operator_checks.py <config.json> wrong-audience
"""
import os
import sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import common  # noqa: E402


def derived_state(cfg):
    operator = common.sign_in(cfg, "operator-reviewer")
    tenant = common.sign_in(cfg, "load-01")
    op_status, _, _ = common.api(cfg, "POST", "/internal/derived-state/check", operator)
    t_status, t_body, _ = common.api(cfg, "POST", "/internal/derived-state/check", tenant)
    code = (t_body or {}).get("code") if isinstance(t_body, dict) else None
    return {"operatorStatus": op_status, "tenantStatus": t_status, "tenantCode": code,
            "pass": op_status == 200 and t_status == 403 and code == "NOT_OPERATOR"}


def publish(cfg, draft):
    reviewer = common.sign_in(cfg, "operator-reviewer")
    publisher = common.sign_in(cfg, "operator-publisher")
    base = "/v1/admin/catalog-drafts/%s" % draft
    steps = {}
    for name, token in (("validate", reviewer), ("approve", reviewer), ("publish", publisher)):
        status, body, _ = common.api(cfg, "POST", base + "/" + name, token)
        steps[name] = {"status": status,
                       "acknowledgment": body.get("acknowledgment") if isinstance(body, dict) else None,
                       "code": body.get("code") if isinstance(body, dict) else None}
        if status >= 300:
            break
    return {"draftId": draft, "steps": steps,
            "pass": steps.get("publish", {}).get("acknowledgment") == "PUBLISHED_COMMITTED"}


def wrong_audience(cfg):
    token = sys.stdin.readline().strip()
    status, _, _ = common.http("POST", cfg["api"].rstrip("/") + "/internal/outbox/drain",
                               headers={"Authorization": "Bearer " + token})
    return {"status": status, "pass": status == 401}


def main():
    cfg = common.load_config(sys.argv[1])
    command = sys.argv[2]
    if command == "derived-state":
        result = derived_state(cfg)
    elif command == "publish":
        result = publish(cfg, sys.argv[3])
    elif command == "wrong-audience":
        result = wrong_audience(cfg)
    else:
        sys.exit("unknown command")
    print(command, "pass=%s" % result["pass"])
    common.write_result(cfg, "operator-" + command, result)


if __name__ == "__main__":
    main()
