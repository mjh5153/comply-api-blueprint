# implements: AC-16, DATA-43, NFR-01 (P5b tooling; offline tests only)
import base64
import json
import os
import socket
import stat
import tempfile
import unittest
import urllib.request

import common
import load
import restore_compare
import token_shape


def fake_token(header, payload):
    enc = lambda o: base64.urlsafe_b64encode(json.dumps(o).encode()).rstrip(b"=").decode()
    return enc(header) + "." + enc(payload) + ".c2ln"


class P5bTest(unittest.TestCase):
    def test_claim_shape_reports_names_never_values(self):
        token = fake_token({"alg": "RS256", "kid": "k1"},
                           {"iss": "https://securetoken.google.com/p", "sub": "secret-subject",
                            "roles": ["A"], "firebase": {"tenant": "t-1", "sign_in_provider": "password"}})
        shape = common.claim_shape(token)
        self.assertEqual(shape["kid"], "k1")
        self.assertIn("sub", shape["claims"])
        self.assertEqual(shape["firebase"], ["sign_in_provider", "tenant"])
        self.assertTrue(shape["rolesIsStringArray"])
        self.assertEqual(shape["signInProvider"], "password")
        self.assertNotIn("secret-subject", json.dumps(shape))
        self.assertNotIn("t-1", json.dumps(shape))

    def test_config_must_be_private(self):
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as f:
            json.dump({"api": "https://x", "users": {}}, f)
        try:
            os.chmod(f.name, 0o644)
            with self.assertRaises(SystemExit):
                common.load_config(f.name)
            os.chmod(f.name, stat.S_IRUSR | stat.S_IWUSR)
            self.assertEqual(common.load_config(f.name)["api"], "https://x")
        finally:
            os.unlink(f.name)

    def test_percentiles_use_nearest_rank(self):
        values = [float(v) for v in range(1, 26)]
        self.assertEqual(load.median(values), 13.0)
        self.assertEqual(load.nearest_rank(values, 95), 24.0)
        self.assertEqual(load.tenant_plan(13, 25)[:3], [0, 1, 2])
        self.assertEqual(sorted(load.tenant_plan(13, 25)).count(0), 2)
        self.assertEqual(sorted(load.tenant_plan(13, 25)).count(12), 1)

    def test_restore_compare_finds_differences_and_rpo(self):
        source = "count|-|catalog_version|1\ncount|t1|scan|3\nchecksum|t1|scan|aa\nlatest|t1|scan|2026-12-03T10:00:00.000000Z\n"
        clone = "count|-|catalog_version|1\ncount|t1|scan|2\nchecksum|t1|scan|bb\nlatest|t1|scan|2026-12-03T09:58:00.000000Z\n"
        report = restore_compare.compare(restore_compare.parse(source), restore_compare.parse(clone),
                                         "2026-12-03T10:00:30Z")
        self.assertFalse(report["equal"])
        self.assertEqual(sorted(report["differences"]), ["checksum|t1|scan", "count|t1|scan", "latest|t1|scan"])
        self.assertEqual(report["rpoSeconds"], 150.0)
        same = restore_compare.compare(restore_compare.parse(source), restore_compare.parse(source),
                                       "2026-12-03T10:00:30Z")
        self.assertTrue(same["equal"])
        self.assertEqual(same["rpoSeconds"], 30.0)


    def test_http_returns_status_zero_when_the_host_is_unreachable(self):
        # Loopback only: a port taken from a bound-then-closed socket refuses the connection. No proxy is used.
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            s.bind(("127.0.0.1", 0))
            port = s.getsockname()[1]
        urllib.request.install_opener(urllib.request.build_opener(urllib.request.ProxyHandler({})))
        try:
            status, body, elapsed = common.http("GET", "http://127.0.0.1:%d/v1/me" % port, timeout=2)
        finally:
            urllib.request.install_opener(None)
        self.assertEqual(status, 0)
        self.assertIsNone(body)
        self.assertGreaterEqual(elapsed, 0)

    def test_restore_compare_fails_on_a_negative_or_large_rpo(self):
        source = "count|t1|scan|3\nlatest|t1|scan|2026-12-03T10:00:00.000000Z\n"
        rows = restore_compare.parse(source)
        at_150 = restore_compare.compare(rows, rows, "2026-12-03T10:02:30Z")
        self.assertEqual(at_150["rpoSeconds"], 150.0)
        self.assertTrue(restore_compare.passes(at_150))
        newer = restore_compare.compare(rows, rows, "2026-12-03T09:59:00Z")
        self.assertEqual(newer["rpoSeconds"], -60.0)
        self.assertFalse(restore_compare.passes(newer))
        late = restore_compare.compare(rows, rows, "2026-12-03T10:05:01Z")
        self.assertFalse(restore_compare.passes(late))
        none = restore_compare.compare(restore_compare.parse("count|t1|scan|3\n"),
                                       restore_compare.parse("count|t1|scan|3\n"), "2026-12-03T10:00:00Z")
        self.assertIsNone(none["rpoSeconds"])
        self.assertFalse(restore_compare.passes(none))

    def test_a_failing_load_worker_records_a_not_completed_entry(self):
        def boom():
            raise RuntimeError("must not appear: https://example.invalid/?key=x")

        entry = load.scan_entry("load-03", boom)
        self.assertEqual(entry["user"], "load-03")
        self.assertNotEqual(entry["status"], "COMPLETED")
        self.assertEqual(entry["error"], "RuntimeError")
        self.assertNotIn("example.invalid", json.dumps(entry))
        ok = load.scan_entry("load-04", lambda: {"status": "COMPLETED", "accepted": 202})
        self.assertEqual(ok, {"status": "COMPLETED", "accepted": 202, "user": "load-04"})

    def test_token_shape_fails_unless_v1_me_returns_200(self):
        shape = {"firebase": ["sign_in_provider", "tenant"], "claims": ["roles"],
                 "rolesIsStringArray": True, "kidInX509Map": True, "meStatus": 200}
        self.assertTrue(token_shape.shape_passes(shape))
        for status in (0, 401, 403, 500, None):
            shape["meStatus"] = status
            self.assertFalse(token_shape.shape_passes(shape), status)

    def test_a_context_holds_no_facts_and_every_scope_is_distinct(self):
        calls = []

        def fake_api(cfg, method, path, token, body=None, headers=None):
            calls.append((method, path, body))
            if path == "/v1/operating-contexts":
                return 201, {"contextVersionId": "ctx-1"}, {}
            return 201, {"scopeVersionId": "scope-%d" % len(calls)}, {}

        real = common.api
        common.api = fake_api
        try:
            self.assertEqual(common.new_context({}, "t"), "ctx-1")
            first = common.new_scope({}, "t", "ctx-1")
            second = common.new_scope({}, "t", "ctx-1")
        finally:
            common.api = real
        # The dev ruleset is empty, so the API refuses any fact (422 FACT_NOT_REQUIRED).
        self.assertEqual(calls[0], ("POST", "/v1/operating-contexts", {"assertions": []}))
        self.assertNotEqual(first, second)
        bodies = [calls[1][2], calls[2][2]]
        for method_path, body in zip([calls[1][:2], calls[2][:2]], bodies):
            self.assertEqual(method_path, ("POST", "/v1/assessment-scopes"))
            self.assertEqual(body["contextVersionId"], "ctx-1")
            self.assertEqual(body["regulations"], {"include": ["hipaa"]})
            self.assertEqual(len(body["items"]), 1)
            item = body["items"][0]
            self.assertEqual((item["kind"], item["included"]), ("SYSTEM", True))
            self.assertRegex(item["ref"], r"^[A-Za-z0-9][A-Za-z0-9_.:/-]{0,127}$")
            self.assertTrue(1 <= len(item["reason"]) <= 500)
        # A completed scan with the same fingerprint deduplicates later requests, so each scope must differ.
        self.assertNotEqual(bodies[0]["items"][0]["ref"], bodies[1]["items"][0]["ref"])


if __name__ == "__main__":
    unittest.main()
