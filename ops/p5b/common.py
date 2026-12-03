# implements: AC-16, DATA-43, NFR-01 (P5b tooling)
"""Shared helpers for the P5b scripts. Standard library only. Never prints a token, password or key."""
import base64
import json
import os
import stat
import sys
import time
import uuid
import urllib.error
import urllib.request

SIGN_IN = "https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key="
X509 = "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com"


def load_config(path):
    mode = os.stat(path).st_mode
    if mode & (stat.S_IRWXG | stat.S_IRWXO):
        sys.exit("config %s must be mode 0600" % path)
    with open(path, encoding="utf-8") as f:
        return json.load(f)


def http(method, url, body=None, headers=None, timeout=60):
    """Returns (status, parsed JSON or None, elapsed seconds). Never raises for an HTTP status or a network error:
    a refused connection, an unreachable host or a timeout returns status 0 and no body, and only the exception's
    class name is written to stderr (never its text, which could carry the URL and so a key)."""
    data = None if body is None else json.dumps(body).encode()
    request = urllib.request.Request(url, data=data, method=method)
    for k, v in (headers or {}).items():
        request.add_header(k, v)
    if data is not None:
        request.add_header("Content-Type", "application/json")
    start = time.monotonic()
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read()
            status = response.status
    except urllib.error.HTTPError as e:
        raw = e.read()
        status = e.code
    except (urllib.error.URLError, TimeoutError, ConnectionError, OSError) as e:
        print("network error:", type(e).__name__, file=sys.stderr)
        raw = b""
        status = 0
    elapsed = time.monotonic() - start
    try:
        parsed = json.loads(raw) if raw else None
    except ValueError:
        parsed = None
    return status, parsed, elapsed


def sign_in(cfg, user):
    """The user's Identity Platform ID token. Fails without echoing the response, which may hold tokens."""
    u = cfg["users"][user]
    status, body, _ = http("POST", SIGN_IN + cfg["webApiKey"],
                           {"email": u["email"], "password": u["password"], "tenantId": u["tenantId"],
                            "returnSecureToken": True})
    if status != 200 or not body or "idToken" not in body:
        error = (body or {}).get("error", {}).get("message", "no message") if isinstance(body, dict) else "?"
        sys.exit("sign-in failed for %s: HTTP %d %s" % (user, status, error))
    return body["idToken"]


def api(cfg, method, path, token, body=None, headers=None):
    h = {"Authorization": "Bearer " + token}
    h.update(headers or {})
    return http(method, cfg["api"].rstrip("/") + path, body, h)


def _segment(token, index):
    part = token.split(".")[index]
    return json.loads(base64.urlsafe_b64decode(part + "=" * (-len(part) % 4)))


def claim_shape(token):
    """Claim names only, plus the facts the spec checks. No claim value is returned except the provider name."""
    header = _segment(token, 0)
    payload = _segment(token, 1)
    firebase = payload.get("firebase") if isinstance(payload.get("firebase"), dict) else {}
    roles = payload.get("roles")
    return {
        "kid": header.get("kid"),
        "alg": header.get("alg"),
        "claims": sorted(payload.keys()),
        "firebase": sorted(firebase.keys()),
        "rolesIsStringArray": isinstance(roles, list) and all(isinstance(r, str) for r in roles),
        "signInProvider": firebase.get("sign_in_provider"),
    }


def write_result(cfg, name, result):
    os.makedirs(cfg["results"], mode=0o700, exist_ok=True)
    path = os.path.join(cfg["results"], "%s-%s.json" % (name, time.strftime("%Y%m%dT%H%M%SZ", time.gmtime())))
    with open(path, "w", encoding="utf-8") as f:
        json.dump(result, f, indent=2, sort_keys=True)
    print("result written to", path)
    return path


def new_context(cfg, token):
    """Creates an operating context with no facts. Returns its version ID.

    The API accepts only facts a published rule or named use case needs, and the dev ruleset is empty (P5b spec
    section 10), so any fact is refused with 422 FACT_NOT_REQUIRED.
    """
    status, body, _ = api(cfg, "POST", "/v1/operating-contexts", token, {"assertions": []})
    if status != 201 and status != 200:
        sys.exit("operating context: HTTP %d" % status)
    return body["contextVersionId"]


def new_scope(cfg, token, context):
    """Creates a HIPAA assessment scope with one system no other scope names. Returns its version ID.

    A scan whose tenant, context, scope and pinned versions match an earlier scan that has not failed or been cancelled
    is deduplicated to it, completed scans included. A distinct scope per scan makes every scan run.
    """
    item = {"kind": "SYSTEM", "ref": "p5b-run-" + uuid.uuid4().hex, "included": True,
            "reason": "P5b check run: a distinct scope per scan, so no scan deduplicates to an earlier one"}
    status, body, _ = api(cfg, "POST", "/v1/assessment-scopes", token,
                          {"contextVersionId": context, "regulations": {"include": ["hipaa"]}, "items": [item]})
    if status != 201 and status != 200:
        sys.exit("assessment scope: HTTP %d" % status)
    return body["scopeVersionId"]
