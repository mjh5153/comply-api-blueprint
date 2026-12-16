import unittest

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


if __name__ == "__main__":
    unittest.main()
