"""Print the images dev's Cloud Run workloads run now, as Terraform tfvars lines.

CI's deploy-dev job moves dev to each green platform push by digest, so dev's tfvars fall behind. Paste this output
into the dev tfvars before any dev Terraform plan, or the plan would roll the images back. Reads only.

    python3 -I ops/dev/live_images.py --project comply-dev-p5b --region us-central1
"""
import argparse
import json
import re
import subprocess
import sys

PINNED = re.compile(r"@sha256:[0-9a-f]{64}$")

# (tfvars variable, gcloud run resource kind, workload name), in the order the dev tfvars list them.
WORKLOADS = (
    ("api_image", "services", "comply-api"),
    ("scan_worker_image", "services", "comply-scan-worker"),
    ("ingestion_image", "jobs", "comply-ingestion"),
)


class NotPinned(Exception):
    pass


class UnexpectedShape(Exception):
    pass


def describe_command(kind, name, project, region):
    return ["gcloud", "run", kind, "describe", name, f"--project={project}", f"--region={region}", "--format=json"]


def gcloud_describe(kind, name, project, region):
    out = subprocess.run(describe_command(kind, name, project, region), check=True, capture_output=True, text=True)
    return json.loads(out.stdout)


def image_of(kind, described):
    template = described["spec"]["template"]
    if kind == "jobs":
        template = template["spec"]["template"]
    return template["spec"]["containers"][0]["image"]


def tfvars_lines(project, region, describe=gcloud_describe):
    lines = []
    for variable, kind, name in WORKLOADS:
        described = describe(kind, name, project, region)
        try:
            image = image_of(kind, described)
        except (KeyError, IndexError, TypeError) as error:
            raise UnexpectedShape(f"{name}: unexpected gcloud describe JSON ({error!r})") from error
        if not PINNED.search(image):
            raise NotPinned(f"{name} runs {image}, which is not pinned by digest")
        lines.append(f'{variable} = "{image}"')
    return lines


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--project", required=True)
    parser.add_argument("--region", required=True)
    args = parser.parse_args(argv)
    try:
        lines = tfvars_lines(args.project, args.region)
    except (NotPinned, UnexpectedShape) as error:
        print(error, file=sys.stderr)
        return 1
    except subprocess.CalledProcessError as error:
        print(f"gcloud failed: {' '.join(error.cmd)}", file=sys.stderr)
        print((error.stderr or "").strip(), file=sys.stderr)
        return 1
    except FileNotFoundError:
        print("gcloud not found: install the Google Cloud CLI and log in", file=sys.stderr)
        return 1
    print("\n".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main())
