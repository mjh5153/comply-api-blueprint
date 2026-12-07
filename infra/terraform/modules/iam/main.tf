# implements: SEC-21, GCP-10, GCP-11, GCP-02, RGW-TF-01
# One service account per workload; predefined least-privilege roles only; no keys are ever created.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

locals {
  roles = {
    api       = ["roles/logging.logWriter", "roles/monitoring.metricWriter", "roles/cloudtrace.agent"]
    ingestion = ["roles/logging.logWriter", "roles/monitoring.metricWriter", "roles/cloudtrace.agent"]
    scan      = ["roles/logging.logWriter", "roles/monitoring.metricWriter", "roles/cloudtrace.agent"]
    publisher = ["roles/logging.logWriter"]
    deploy    = ["roles/run.developer"]
    # Runs the comply-db-bootstrap job by hand; its only other grants are secret accessors (modules/comply-stack).
    bootstrap = ["roles/logging.logWriter"]
    # Holds no project role; its only grants are run.invoker on the ingestion job (modules/scheduler) and on the API
    # service, for the outbox drain (modules/comply-stack).
    scheduler = []
    # comply-web serves static pages and calls nothing in Google Cloud; Cloud Run collects its stdout logs itself.
    web = []
  }
  bindings = flatten([
    for account, roles in local.roles : [for role in roles : { account = account, role = role }]
  ])
}

resource "google_service_account" "this" {
  for_each     = local.roles
  project      = var.project_id
  account_id   = "comply-${each.key}"
  display_name = "comply ${each.key} workload"
}

resource "google_project_iam_member" "this" {
  for_each = { for b in local.bindings : "${b.account}/${b.role}" => b }
  project  = var.project_id
  role     = each.value.role
  member   = "serviceAccount:${google_service_account.this[each.value.account].email}"
}

# The deploy identity may deploy revisions that run as the runtime accounts, and nothing else.
resource "google_service_account_iam_member" "deploy_acts_as_runtime" {
  for_each           = toset(["api", "ingestion", "scan", "web"])
  service_account_id = google_service_account.this[each.key].name
  role               = "roles/iam.serviceAccountUser"
  member             = "serviceAccount:${google_service_account.this["deploy"].email}"
}

output "deploy_account_email" {
  value = google_service_account.this["deploy"].email
}

output "emails" {
  value = { for k, sa in google_service_account.this : k => sa.email }
}

output "deploy_account_name" {
  value = google_service_account.this["deploy"].name
}
