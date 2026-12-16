# Dev scripts

Small Python 3 scripts (standard library only) for dev. Run each with `python3 -I`. They are not part of the Maven
build or CI.

| Script | Purpose |
|---|---|
| `live_images.py` | Prints the images dev's `comply-api`, `comply-scan-worker` and `comply-ingestion` run now, as dev tfvars lines. Run it, and paste its output into the dev tfvars, before any dev Terraform plan (CI's `deploy-dev` job moves dev ahead of Terraform). It calls `gcloud run ... describe` only, so it needs a `gcloud` login and the human's go-ahead like any GCP call. On failure it prints gcloud's error (or that gcloud is missing) to stderr and exits 1 without partial output. |

Offline tests: `python3 -I -m unittest discover -s ops/dev -p 'test_*.py'`.
