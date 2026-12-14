# implements: GCP-01, GCP-09, TF-08, REL-09, SEC-01, RGW-TF-02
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

variable "min_instances" {
  type    = number
  default = 0
}

variable "max_instances" {
  type = number
  validation {
    condition     = var.max_instances >= 1 && var.max_instances <= 10
    error_message = "max_instances must be between 1 and 10 (connection budget, ADR-011)."
  }
}

variable "max_concurrency" {
  type    = number
  default = 20
}

variable "ingress" {
  type    = string
  default = "INGRESS_TRAFFIC_ALL"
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

variable "custom_audiences" {
  type        = list(string)
  default     = []
  description = "Extra audiences Cloud Run accepts in an invoker's OIDC token, besides the service URL"
}

variable "invoker_iam_disabled" {
  type        = bool
  default     = false
  description = "Skip Cloud Run's invoker IAM check; only for a service that authenticates every caller itself"
}

resource "google_cloud_run_v2_service" "this" {
  project              = var.project_id
  name                 = var.name
  location             = var.region
  ingress              = var.ingress
  custom_audiences     = var.custom_audiences
  invoker_iam_disabled = var.invoker_iam_disabled

  template {
    service_account                  = var.service_account_email
    max_instance_request_concurrency = var.max_concurrency

    scaling {
      min_instance_count = var.min_instances
      max_instance_count = var.max_instances
    }

    vpc_access {
      egress = "PRIVATE_RANGES_ONLY"
      network_interfaces {
        subnetwork = var.subnetwork_id
      }
    }

    containers {
      image = var.image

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

      startup_probe {
        period_seconds    = 5
        failure_threshold = 24
        http_get {
          path = "/readyz"
        }
      }

      liveness_probe {
        http_get {
          path = "/livez"
        }
      }
    }
  }

  lifecycle {
    # The provider reports a service-level scaling block that this module never sets; only the template's scaling
    # (min and max instances) is managed, so the service-level block is ignored to keep plans clean (RGW-TF-02).
    ignore_changes = [scaling]
  }
}

output "name" {
  value = google_cloud_run_v2_service.this.name
}

output "uri" {
  value = google_cloud_run_v2_service.this.uri
}
