# implements: GCP-05, GCP-13, REL-09, TF-08
# Deploy-time logins (ADR-003): this module creates no database users and no role memberships, because
# google_sql_user cannot GRANT role membership. The comply-db-bootstrap Cloud Run job (modules/comply-stack,
# db-bootstrap.sh) does it from inside the VPC, with passwords taken from Secret Manager (never from Terraform state):
#   pre-v1  (before Flyway V1): comply_migrator LOGIN CREATEROLE, and CREATE on the database;
#   post-v1 (after V1 created the group roles): comply_api, comply_worker, comply_ingestion, comply_relay,
#           comply_disposer and comply_publisher, each granted its group role by comply_migrator.
# The order is in docs/runbooks/operations.md, "First deployment".
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "region" {
  type = string
}

variable "network_id" {
  type = string
}

variable "tier" {
  type = string
}

variable "availability_type" {
  type = string
  validation {
    condition     = contains(["ZONAL", "REGIONAL"], var.availability_type)
    error_message = "availability_type must be ZONAL or REGIONAL."
  }
}

variable "deletion_protection_enabled" {
  type        = bool
  description = "Cloud SQL deletion protection on the instance settings; true in prod, false in dev"
}

variable "max_connections" {
  type        = number
  description = "Explicit cap; ADR-011 budget is checked against it by InfraPolicyTest"
}

resource "google_sql_database_instance" "main" {
  project             = var.project_id
  name                = "comply-pg"
  region              = var.region
  database_version    = "POSTGRES_16"
  deletion_protection = true

  settings {
    edition           = "ENTERPRISE"
    tier              = var.tier
    availability_type = var.availability_type

    deletion_protection_enabled = var.deletion_protection_enabled

    backup_configuration {
      enabled                        = true
      point_in_time_recovery_enabled = true
    }

    ip_configuration {
      ipv4_enabled    = false
      private_network = var.network_id
      ssl_mode        = "ENCRYPTED_ONLY"
    }

    database_flags {
      name  = "max_connections"
      value = tostring(var.max_connections)
    }

    insights_config {
      query_insights_enabled = true
    }
  }
}

resource "google_sql_database" "comply" {
  project  = var.project_id
  instance = google_sql_database_instance.main.name
  name     = "comply"
}

output "private_ip" {
  value = google_sql_database_instance.main.private_ip_address
}
