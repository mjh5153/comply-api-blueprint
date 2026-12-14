# implements: RGW-TF-01, RGW-TF-02
# comply-web: the operator workbench's static pages on nginx (RGW spec section 1 decision 2, section 7). Public like
# any web page: the pages hold no data, and every API call carries the operator's own Identity Platform token, which
# the API checks. No VPC access, no secrets, no database; scales to zero.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type        = string
  description = "The Google Cloud project that runs the service"
}

variable "region" {
  type        = string
  description = "The Cloud Run region"
}

variable "name" {
  type        = string
  default     = "comply-web"
  description = "The Cloud Run service name"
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
  type        = string
  description = "The service account the service runs as (it holds no roles)"
}

variable "origin" {
  type        = string
  description = "The service's expected https origin, which the API allows through CORS; checked after apply"
  validation {
    condition     = can(regex("^https://[a-z0-9.-]+$", var.origin))
    error_message = "origin must be an https origin without a path or trailing slash."
  }
}

variable "max_instances" {
  type        = number
  default     = 2
  description = "The most instances the service may scale to, 1 to 4"
  validation {
    condition     = var.max_instances >= 1 && var.max_instances <= 4
    error_message = "max_instances must be between 1 and 4."
  }
}

variable "env" {
  type        = map(string)
  description = "COMPLY_API_ORIGIN, COMPLY_FIREBASE_API_KEY and COMPLY_OPERATOR_TENANT_ID (web/nginx/05-comply-config.sh)"
  validation {
    condition = alltrue([for k in ["COMPLY_API_ORIGIN", "COMPLY_FIREBASE_API_KEY", "COMPLY_OPERATOR_TENANT_ID"] :
    contains(keys(var.env), k)])
    error_message = "env must set COMPLY_API_ORIGIN, COMPLY_FIREBASE_API_KEY and COMPLY_OPERATOR_TENANT_ID."
  }
}

resource "google_cloud_run_v2_service" "this" {
  project  = var.project_id
  name     = var.name
  location = var.region
  ingress  = "INGRESS_TRAFFIC_ALL"
  # Static pages for a browser: no invoker check. The pages hold no data; the API authenticates every call.
  invoker_iam_disabled = true

  template {
    service_account                  = var.service_account_email
    max_instance_request_concurrency = 80
    execution_environment            = "EXECUTION_ENVIRONMENT_GEN1"

    scaling {
      min_instance_count = 0
      max_instance_count = var.max_instances
    }

    containers {
      image = var.image

      ports {
        container_port = 8080
      }

      resources {
        cpu_idle = true
        limits = {
          cpu    = "1"
          memory = "128Mi"
        }
      }

      dynamic "env" {
        for_each = var.env
        content {
          name  = env.key
          value = env.value
        }
      }

      startup_probe {
        period_seconds    = 2
        failure_threshold = 15
        tcp_socket {
          port = 8080
        }
      }
    }
  }

  lifecycle {
    # The provider reports a service-level scaling block that this module never sets; only the template's scaling
    # (min and max instances) is managed, so the service-level block is ignored to keep plans clean (RGW-TF-02).
    ignore_changes = [scaling]

    postcondition {
      condition     = contains(self.urls, var.origin)
      error_message = "the service's URLs do not include var.origin, so the API's COMPLY_WEB_ORIGINS would not match."
    }
  }
}

output "name" {
  value = google_cloud_run_v2_service.this.name
}

# The deterministic URL, the one origin the API allows. The service's own `uri` is its older hashed URL, which the API
# would refuse, so operators must use this one.
output "uri" {
  value = one([for url in google_cloud_run_v2_service.this.urls : url if url == var.origin])
}
