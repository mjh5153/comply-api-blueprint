import contextlib
import io
import json
import subprocess
import unittest
from unittest import mock

import live_images

API = "us-central1-docker.pkg.dev/p/comply/comply-api@sha256:" + "a" * 64
WORKER = "us-central1-docker.pkg.dev/p/comply/comply-scan-worker@sha256:" + "b" * 64
INGESTION = "us-central1-docker.pkg.dev/p/comply/comply-ingestion@sha256:" + "c" * 64


def service(image):
    return {"kind": "Service", "spec": {"template": {"spec": {"containers": [{"image": image}]}}}}


def job(image):
    return {"kind": "Job", "spec": {"template": {"spec": {"template": {"spec": {"containers": [{"image": image}]}}}}}}


class LiveImagesTest(unittest.TestCase):
    def describe(self, images):
        calls = []

        def fake(kind, name, project, region):
            calls.append((kind, name, project, region))
            return images[name]

        return fake, calls

    def test_prints_the_three_tfvars_lines_in_terraform_order(self):
        fake, calls = self.describe({"comply-api": service(API), "comply-scan-worker": service(WORKER),
                                     "comply-ingestion": job(INGESTION)})

        lines = live_images.tfvars_lines("p", "us-central1", fake)

        self.assertEqual(lines, [f'api_image = "{API}"', f'scan_worker_image = "{WORKER}"',
                                 f'ingestion_image = "{INGESTION}"'])
        self.assertEqual(calls, [("services", "comply-api", "p", "us-central1"),
                                 ("services", "comply-scan-worker", "p", "us-central1"),
                                 ("jobs", "comply-ingestion", "p", "us-central1")])

    def test_refuses_an_image_that_is_not_pinned_by_digest(self):
        fake, _ = self.describe({"comply-api": service("us-central1-docker.pkg.dev/p/comply/comply-api:abc123"),
                                 "comply-scan-worker": service(WORKER), "comply-ingestion": job(INGESTION)})

        with self.assertRaisesRegex(live_images.NotPinned, "comply-api"):
            live_images.tfvars_lines("p", "us-central1", fake)

    def test_gcloud_command_reads_only(self):
        self.assertEqual(live_images.describe_command("jobs", "comply-ingestion", "p", "us-central1"),
                         ["gcloud", "run", "jobs", "describe", "comply-ingestion", "--project=p",
                          "--region=us-central1", "--format=json"])


def fake_run(outcomes):
    """Stand in for subprocess.run. outcomes maps a workload name to a described dict or an exception to raise."""
    def run(cmd, **kwargs):
        outcome = outcomes[cmd[4]]
        if isinstance(outcome, BaseException):
            raise outcome
        return subprocess.CompletedProcess(cmd, 0, stdout=json.dumps(outcome), stderr="")
    return run


HEALTHY = {"comply-api": service(API), "comply-scan-worker": service(WORKER), "comply-ingestion": job(INGESTION)}


class MainTest(unittest.TestCase):
    def run_main(self, run):
        out, err = io.StringIO(), io.StringIO()
        with mock.patch("live_images.subprocess.run", side_effect=run), \
                contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = live_images.main(["--project", "p", "--region", "us-central1"])
        return code, out.getvalue(), err.getvalue()

    def test_success_prints_the_three_lines_and_returns_zero(self):
        code, out, err = self.run_main(fake_run(HEALTHY))

        self.assertEqual(code, 0)
        self.assertEqual(out, f'api_image = "{API}"\nscan_worker_image = "{WORKER}"\n'
                              f'ingestion_image = "{INGESTION}"\n')
        self.assertEqual(err, "")

    def test_gcloud_failure_shows_gcloud_stderr_and_prints_nothing_to_stdout(self):
        gcloud_error = subprocess.CalledProcessError(
            1, ["gcloud", "run", "services", "describe", "comply-api"],
            stderr="ERROR: (gcloud.run.services.describe) You do not currently have an active account selected.\n")
        outcomes = dict(HEALTHY, **{"comply-api": gcloud_error})

        code, out, err = self.run_main(fake_run(outcomes))

        self.assertEqual(code, 1)
        self.assertEqual(out, "")
        self.assertIn("You do not currently have an active account selected.", err)
        self.assertIn("gcloud run services describe comply-api", err)
        self.assertNotIn("Traceback", err)

    def test_missing_gcloud_says_so_and_prints_nothing_to_stdout(self):
        code, out, err = self.run_main(fake_run(dict(HEALTHY, **{"comply-api": FileNotFoundError("gcloud")})))

        self.assertEqual(code, 1)
        self.assertEqual(out, "")
        self.assertIn("gcloud not found", err)
        self.assertNotIn("Traceback", err)

    def test_unexpected_json_names_the_workload_and_prints_nothing_to_stdout(self):
        broken = {"kind": "Service"}  # no "spec"
        code, out, err = self.run_main(fake_run(dict(HEALTHY, **{"comply-api": broken})))

        self.assertEqual(code, 1)
        self.assertEqual(out, "")
        self.assertIn("comply-api", err)
        self.assertNotIn("Traceback", err)


if __name__ == "__main__":
    unittest.main()
