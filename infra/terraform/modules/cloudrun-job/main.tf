# implements: GCP-02, REL-01, TF-08, GCP-08
# One task at a time (the connection budget counts one ingestion pool); a failed task is rerun, and a rerun is
# idempotent for its scheduled date.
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

variable "name" {
  type = string
}

variable "image" {
  type        = string
  description = "Immutable image reference pinned by digest"
  validation {
    condition     = can(regex("@sha256:[0-9a-f]{64}$", var.image))
    error_message = "image must be pinned by digest (…@sha256:<64 hex>)."
  }
}

variable "service_account_email" {
  type = string
}

variable "subnetwork_id" {
  type = string
}

variable "env" {
  type    = map(string)
  default = {}
}

variable "env_from_sm" {
  type        = map(string)
  default     = {}
  description = "environment variable name -> Secret Manager secret id"
}

variable "command" {
  type        = list(string)
  default     = []
  description = "Container entrypoint override; empty keeps the image's own"
}

variable "args" {
  type        = list(string)
  default     = []
  description = "Container arguments; empty keeps the image's own"
}

resource "google_cloud_run_v2_job" "this" {
  project  = var.project_id
  name     = var.name
  location = var.region

  template {
    task_count  = 1
    parallelism = 1

    template {
      service_account = var.service_account_email
      max_retries     = 3
      timeout         = "1800s"

      # Private ranges (Cloud SQL) go through the VPC; the registry hosts are reached directly.
      vpc_access {
        egress = "PRIVATE_RANGES_ONLY"
        network_interfaces {
          subnetwork = var.subnetwork_id
        }
      }

      containers {
        image   = var.image
        command = var.command
        args    = var.args

        resources {
          limits = {
            cpu    = "1"
            memory = "1Gi"
          }
        }

        dynamic "env" {
          for_each = var.env
          content {
            name  = env.key
            value = env.value
          }
        }

        dynamic "env" {
          for_each = var.env_from_sm
          iterator = each
          content {
            name = each.key
            value_source {
              secret_key_ref {
                secret  = each.value
                version = "latest"
              }
            }
          }
        }
      }
    }
  }
}

output "name" {
  value = google_cloud_run_v2_job.this.name
}
