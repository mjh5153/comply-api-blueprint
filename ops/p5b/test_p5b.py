# implements: AC-16, DATA-43, NFR-01 (P5b tooling; offline tests only)
import base64
import json
import os
import stat
import tempfile
import unittest

import common
import load
import restore_compare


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


if __name__ == "__main__":
    unittest.main()
