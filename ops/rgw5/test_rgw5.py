# implements: RGW-OPS-01, RGW-TF-01 (RGW-5 tooling; offline tests only, nothing leaves 127.0.0.1)
import http.server
import json
import os
import stat
import tempfile
import threading
import unittest
from unittest import mock

import ai_run
import cost_table
import web_check

API = "https://comply-api-123.europe-west1.run.app"
WEB = "https://comply-web-123.europe-west1.run.app"
CSP = ("default-src 'self'; style-src 'self' 'nonce-abc'; connect-src 'self' " + API
       + " https://identitytoolkit.googleapis.com https://securetoken.googleapis.com; frame-ancestors 'none'; "
         "base-uri 'self'; form-action 'self'; object-src 'none'")
PAGE = {"content-security-policy": CSP, "x-content-type-options": "nosniff", "referrer-policy": "no-referrer",
        "cache-control": "no-cache"}
USAGE = """2026-12-08 10:00:01 draft|d-1|DRAFT_AI_PROPOSED
run|r-1|STAGED|-|1|WITHIN|42
usage|model-x|CHANGE_IMPACT|1|1000|200|900|1500
usage|model-x|RULE_PROPOSAL|1|3000|800|2900|1500
usage|model-x|VERIFIER|1|2000|100|850|1500
total|3|6000|1100|4650
proposals|AI_PROPOSED|1
"""


class Rgw5Test(unittest.TestCase):
    def test_a_run_passes_only_when_staged_with_proposals(self):
        ok = ai_run.summarize("d-1", 200, {"runId": "r-1", "state": "STAGED", "reason": None,
                                           "proposalIds": ["p-1", "p-2"]}, 41.26)
        self.assertEqual(ok["proposalCount"], 2)
        self.assertEqual(ok["elapsedSeconds"], 41.3)
        self.assertTrue(ok["pass"])
        failed = ai_run.summarize("d-1", 200, {"runId": "r-1", "state": "FAILED_CLOSED", "reason": "BUDGET_TIME",
                                               "proposalIds": []}, 120.0)
        self.assertEqual(failed["reason"], "BUDGET_TIME")
        self.assertFalse(failed["pass"])
        self.assertFalse(ai_run.summarize("d-1", 200, {"state": "STAGED", "proposalIds": []}, 1.0)["pass"])
        disabled = ai_run.summarize("d-1", 404, {"code": "FEATURE_DISABLED"}, 0.2)
        self.assertEqual(disabled["code"], "FEATURE_DISABLED")
        self.assertFalse(disabled["pass"])
        self.assertFalse(ai_run.summarize("d-1", 0, None, 300.0)["pass"])

    def test_a_staged_run_with_no_proposals_exits_3_and_records_its_impact_counts(self):
        counts = {"NEW": 0, "SUBSTANTIVE": 0, "EDITORIAL": 2, "UNCHANGED": 5}
        empty = ai_run.summarize("d-1", 200, {"runId": "r-1", "state": "STAGED", "outcome": "NO_PROPOSALS",
                                              "reason": None, "proposalIds": [], "impactCounts": counts}, 30.0)
        self.assertEqual(empty["outcome"], "NO_PROPOSALS")
        self.assertEqual(empty["impactCounts"], counts)
        self.assertFalse(empty["pass"])
        self.assertEqual(ai_run.exit_code(empty), 3)
        proposed = ai_run.summarize("d-1", 200, {"state": "STAGED", "outcome": "PROPOSED", "proposalIds": ["p"]}, 1.0)
        self.assertEqual(ai_run.exit_code(proposed), 0)
        failed = ai_run.summarize("d-1", 200, {"state": "FAILED_CLOSED", "outcome": "FAILED_CLOSED",
                                               "reason": "MODEL_ERROR", "proposalIds": []}, 1.0)
        self.assertEqual(ai_run.exit_code(failed), 1)
        # an older API without outcome: a staged empty run is still a failure, never a silent 3
        self.assertEqual(ai_run.exit_code(ai_run.summarize("d-1", 200, {"state": "STAGED", "proposalIds": []}, 1.0)),
                         1)
        self.assertEqual(ai_run.exit_code(ai_run.summarize("d-1", 0, None, 300.0)), 1)

    def test_the_run_refuses_a_draft_id_that_is_not_a_uuid_before_reading_the_config(self):
        with mock.patch.object(ai_run.common, "load_config") as load:
            for argv in (["ai_run.py", "c.json"], ["ai_run.py", "c.json", "../x"],
                         ["ai_run.py", "c.json", "D0C0FFEE-0000-0000-0000-000000000000"]):
                with self.assertRaises(SystemExit):
                    ai_run.main(argv)
            load.assert_not_called()

    def test_the_run_calls_the_endpoint_once_with_no_body_and_a_long_timeout(self):
        draft = "0b5e7a2c-6f1d-4c3e-9a8b-3d2f1e0c9b7a"
        with tempfile.TemporaryDirectory() as results:
            cfg = {"api": API + "/", "results": results}
            with mock.patch.object(ai_run.common, "load_config", return_value=cfg), \
                    mock.patch.object(ai_run.common, "sign_in", return_value="tok") as sign_in, \
                    mock.patch.object(ai_run.common, "http",
                                      return_value=(200, {"runId": "r", "state": "STAGED", "reason": None,
                                                          "proposalIds": ["p"]}, 3.0)) as http:
                self.assertEqual(ai_run.main(["ai_run.py", "c.json", draft]), 0)
            sign_in.assert_called_once_with(cfg, "operator-reviewer")
            http.assert_called_once_with("POST", API + "/v1/admin/catalog-drafts/" + draft + "/ai-proposals", None,
                                         {"Authorization": "Bearer tok"}, timeout=300)
            written = os.listdir(results)
            self.assertEqual(len(written), 1)
            with open(os.path.join(results, written[0]), encoding="utf-8") as f:
                self.assertNotIn("tok", f.read())

    def test_page_checks_require_the_exact_connect_src_and_the_security_headers(self):
        self.assertTrue(all(web_check.page_checks("root", 200, PAGE, API).values()))
        recaptcha = dict(PAGE, **{"content-security-policy": CSP.replace(
            "securetoken.googleapis.com;", "securetoken.googleapis.com https://www.google.com;")})
        self.assertFalse(web_check.page_checks("root", 200, recaptcha, API)["root.connectSrc"])
        other_api = web_check.page_checks("root", 200, PAGE, "https://elsewhere.run.app")
        self.assertFalse(other_api["root.connectSrc"])
        inline = dict(PAGE, **{"content-security-policy": CSP + "; script-src 'self' 'unsafe-inline'"})
        self.assertFalse(web_check.page_checks("root", 200, inline, API)["root.noUnsafeInline"])
        bare = web_check.page_checks("root", 200, {}, API)
        self.assertEqual(sorted(k for k, ok in bare.items() if ok), ["root.status"])

    def test_config_checks_compare_the_key_without_returning_it(self):
        config = {"apiOrigin": API, "firebaseApiKey": "k-123", "operatorTenantId": "operators-1"}
        checks = web_check.config_checks(200, {"cache-control": "no-store"}, config, API, "operators-1", "k-123")
        self.assertTrue(all(checks.values()))
        self.assertNotIn("k-123", json.dumps(checks))
        wrong = web_check.config_checks(200, {"cache-control": "no-cache"}, dict(config, firebaseApiKey="k-9"), API,
                                        "operators-1", "k-123")
        self.assertEqual(sorted(k for k, ok in wrong.items() if not ok),
                         ["config.firebaseApiKeyMatches", "config.noStore"])
        self.assertFalse(all(web_check.config_checks(200, {}, None, API, "operators-1", "k-123").values()))

    def test_preflight_checks_allow_only_the_web_origin(self):
        allowed = {"access-control-allow-origin": WEB, "access-control-allow-methods": "GET,POST,PUT,DELETE"}
        self.assertTrue(all(web_check.preflight_checks("preflight", 200, allowed, WEB, True).values()))
        self.assertFalse(web_check.preflight_checks("preflight", 200, {"access-control-allow-origin": "*"}, WEB,
                                                    True)["preflight.allowOrigin"])
        self.assertTrue(web_check.preflight_checks("otherOrigin", 403, {}, "https://x", False)["otherOrigin.notAllowed"])
        self.assertFalse(web_check.preflight_checks("otherOrigin", 200, {"access-control-allow-origin": "https://x"},
                                                    "https://x", False)["otherOrigin.notAllowed"])

    def test_fetch_returns_status_headers_and_body_from_a_local_server(self):
        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                self.send_response(418)
                self.send_header("X-Content-Type-Options", "nosniff")
                self.end_headers()
                self.wfile.write(b"teapot")

            def log_message(self, *args):
                pass

        server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
        thread = threading.Thread(target=server.serve_forever, daemon=True)
        thread.start()
        try:
            status, headers, body = web_check.fetch("GET", "http://127.0.0.1:%d/" % server.server_port)
        finally:
            server.shutdown()
            server.server_close()
        self.assertEqual((status, headers["x-content-type-options"], body), (418, "nosniff", b"teapot"))

    def test_the_cost_table_reads_the_job_lines_and_sums_in_dollars(self):
        text = cost_table.table(cost_table.parse(USAGE))
        self.assertIn("Draft `d-1`, now `DRAFT_AI_PROPOSED`.", text)
        self.assertIn("Run `r-1`: `STAGED`, reason `-`, 1 iteration(s), budget `WITHIN`, 42 s.", text)
        self.assertIn("Proposals: 1 AI_PROPOSED.", text)
        self.assertIn("| Output tokens (with thinking) |", text)
        self.assertIn("| model-x | RULE_PROPOSAL | 1 | 3000 | 800 | $0.002900 | 1500 ms |", text)
        self.assertIn("| **Total** | | 3 | 6000 | 1100 | $0.004650 | |", text)
        with self.assertRaises(ValueError):
            cost_table.parse(USAGE.replace("total|3|6000|1100|4650", "total|3|6000"))
        with self.assertRaises(ValueError):
            cost_table.parse("run|r-1|STAGED|-|1|WITHIN|42\n")

    def test_config_must_still_be_private(self):
        with tempfile.NamedTemporaryFile("w", suffix=".json", delete=False) as f:
            json.dump({"api": API, "web": WEB}, f)
        try:
            os.chmod(f.name, 0o640)
            with self.assertRaises(SystemExit):
                web_check.main(["web_check.py", f.name])
            os.chmod(f.name, stat.S_IRUSR | stat.S_IWUSR)
            self.assertEqual(web_check.common.load_config(f.name)["web"], WEB)
        finally:
            os.unlink(f.name)


if __name__ == "__main__":
    unittest.main()
