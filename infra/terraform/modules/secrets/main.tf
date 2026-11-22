# implements: GCP-08
# Secret containers only. Values are added out of band by an operator; Terraform state never holds them.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "accessors" {
  type        = map(list(string))
  description = "secret id -> workload account keys (api, scan, ingestion, ...) allowed to read it"
}

variable "service_account_emails" {
  type = map(string)
}

locals {
  grants = flatten([
    for secret, accounts in var.accessors : [for account in accounts : { secret = secret, account = account }]
  ])
}

resource "google_secret_manager_secret" "this" {
  for_each  = var.accessors
  project   = var.project_id
  secret_id = each.key
  replication {
    auto {}
  }
}

resource "google_secret_manager_secret_iam_member" "accessor" {
  for_each  = { for g in local.grants : "${g.secret}/${g.account}" => g }
  project   = var.project_id
  secret_id = google_secret_manager_secret.this[each.value.secret].secret_id
  role      = "roles/secretmanager.secretAccessor"
  member    = "serviceAccount:${var.service_account_emails[each.value.account]}"
}

output "ids" {
  value = { for k, s in google_secret_manager_secret.this : k => s.secret_id }
}
