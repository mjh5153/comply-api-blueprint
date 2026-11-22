# implements: GCP-05, GCP-13, REL-09, TF-08
# TRACK (deploy-time gap, ADR-003): a deploy-time step is required, in this order.
#   This module creates no database users and no role memberships. google_sql_user can create a LOGIN user but
#   cannot GRANT role membership, and nothing else in this repository does it. Out of band, with passwords taken
#   from Secret Manager (never from Terraform state):
#   1. Before Flyway V1: the comply_migrator login exists with CREATEROLE, so V1 can create the NOLOGIN group roles
#      (api_rw, worker_rw, ingestion_rw, publisher, migrator):
#        CREATE ROLE comply_migrator LOGIN CREATEROLE;   (distinct from every runtime login)
#   2. After Flyway V1 has created those group roles (the grants fail before then):
#        CREATE ROLE comply_api LOGIN;       GRANT api_rw       TO comply_api;
#        CREATE ROLE comply_worker LOGIN;    GRANT worker_rw    TO comply_worker;
#        CREATE ROLE comply_ingestion LOGIN; GRANT ingestion_rw TO comply_ingestion;
#   No provider or SQL execution mechanism is invented here.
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
