# implements: RGW-TF-01, RGW-WEB-03 (RGW-5 tooling)
"""Checks the deployed comply-web and the API's CORS answer to it, without signing in.

Usage:
  python3 -I ops/rgw5/web_check.py <config.json>

Reads "web" (the comply-web origin), "api", "webApiKey" and users.operator-reviewer.tenantId from the config. Checks:
  - the page and a deep link answer 200 with the CSP, nosniff, no-referrer and no-cache headers;
  - /config.json names the API origin and the operators' tenant, and carries the config's web API key (compared, never
    printed), with Cache-Control no-store;
  - the API's preflight from the web origin allows it, and a preflight from another origin is not allowed.
"""
import json
import os
import sys
import urllib.error
import urllib.request

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "p5b"))
import common  # noqa: E402

OTHER_ORIGIN = "https://not-comply.example"
CONNECT_HOSTS = ("https://identitytoolkit.googleapis.com", "https://securetoken.googleapis.com")


def fetch(method, url, headers=None, timeout=30):
    """Returns (status, lower-case header dict, body bytes); status 0 and no body on a network error."""
    request = urllib.request.Request(url, method=method)
    for k, v in (headers or {}).items():
        request.add_header(k, v)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            return response.status, {k.lower(): v for k, v in response.headers.items()}, response.read()
    except urllib.error.HTTPError as e:
        return e.code, {k.lower(): v for k, v in e.headers.items()}, e.read()
    except (urllib.error.URLError, TimeoutError, ConnectionError, OSError) as e:
        print("network error:", type(e).__name__, file=sys.stderr)
        return 0, {}, b""


def page_checks(name, status, headers, api):
    csp = headers.get("content-security-policy", "")
    directives = {d.strip().split(" ")[0]: d.strip().split(" ")[1:] for d in csp.split(";") if d.strip()}
    connect = directives.get("connect-src", [])
    return {
        name + ".status": status == 200,
        name + ".connectSrc": connect == ["'self'", api] + list(CONNECT_HOSTS),
        name + ".frameAncestors": directives.get("frame-ancestors") == ["'none'"],
        name + ".noUnsafeInline": bool(csp) and "'unsafe-inline'" not in csp and "'unsafe-eval'" not in csp,
        name + ".nosniff": headers.get("x-content-type-options") == "nosniff",
        name + ".noReferrer": headers.get("referrer-policy") == "no-referrer",
        name + ".noCache": headers.get("cache-control") == "no-cache",
    }


def config_checks(status, headers, config, api, tenant, key):
    config = config if isinstance(config, dict) else {}
    return {
        "config.status": status == 200,
        "config.noStore": headers.get("cache-control") == "no-store",
        "config.apiOrigin": config.get("apiOrigin") == api,
        "config.operatorTenantId": config.get("operatorTenantId") == tenant,
        "config.firebaseApiKeyMatches": config.get("firebaseApiKey") == key,
    }


def preflight_checks(name, status, headers, origin, allowed):
    allow = headers.get("access-control-allow-origin")
    if allowed:
        methods = [m.strip() for m in headers.get("access-control-allow-methods", "").split(",")]
        return {
            name + ".status": status in (200, 204),
            name + ".allowOrigin": allow == origin,
            name + ".allowsGet": "GET" in methods,
        }
    return {name + ".notAllowed": allow is None and status in (200, 204, 403)}


def main(argv):
    if len(argv) != 2:
        sys.exit(__doc__)
    cfg = common.load_config(argv[1])
    web, api = cfg["web"].rstrip("/"), cfg["api"].rstrip("/")
    tenant = cfg["users"]["operator-reviewer"]["tenantId"]
    checks = {}
    for name, path in (("root", "/"), ("deepLink", "/drafts")):
        status, headers, _ = fetch("GET", web + path)
        checks.update(page_checks(name, status, headers, api))
    status, headers, body = fetch("GET", web + "/config.json")
    try:
        config = json.loads(body) if body else None
    except ValueError:
        config = None
    checks.update(config_checks(status, headers, config, api, tenant, cfg["webApiKey"]))
    request = {"Access-Control-Request-Method": "GET", "Access-Control-Request-Headers": "authorization"}
    for name, origin, allowed in (("preflight", web, True), ("otherOrigin", OTHER_ORIGIN, False)):
        status, headers, _ = fetch("OPTIONS", api + "/v1/me", dict(request, Origin=origin))
        checks.update(preflight_checks(name, status, headers, origin, allowed))
    failed = sorted(k for k, ok in checks.items() if not ok)
    result = {"web": web, "checks": checks, "failed": failed, "pass": not failed}
    print("checks=%d failed=%s pass=%s" % (len(checks), ",".join(failed) or "-", result["pass"]))
    common.write_result(cfg, "web-check", result)
    return 0 if result["pass"] else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
