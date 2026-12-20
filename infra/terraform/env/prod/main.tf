# implements: GCP-10, REL-09, TF-08, RGW-TF-01
# Validate only (terraform init -backend=false && terraform validate). plan/apply require explicit human approval.
terraform {
  required_version = ">= 1.6"
  required_providers {
    google = {
      source  = "hashicorp/google"
      version = "~> 6.0"
    }
  }
  backend "gcs" {}
}

variable "project_id" {
  type = string
}

variable "region" {
  type    = string
  default = "us-central1"
}

variable "github_repository" {
  type = string
}

variable "api_image" {
  type = string
}

variable "scan_worker_image" {
  type = string
}

variable "ingestion_image" {
  type = string
}

variable "bootstrap_image" {
  type = string
}

variable "operator_tenant_id" {
  type    = string
  default = ""
}

variable "notification_channels" {
  type    = list(string)
  default = []
}

variable "web_image" {
  type        = string
  description = "The comply-web image, pinned by digest"
}

variable "firebase_api_key" {
  type        = string
  description = "The project's browser API key for Identity Platform sign-in; public in every page, never a secret"

  sensitive = true
}

variable "operator_idp_tenant_id" {
  type        = string
  description = "The operators' Identity Platform tenant ID (not the Comply operator_tenant_id UUID)"
}

variable "web_domain" {
  type        = string
  description = "comply-web's public hostname; empty means no custom domain"
  default     = ""
}

variable "api_domain" {
  type        = string
  description = "comply-api's public hostname; empty means no custom domain"
  default     = ""
}

variable "web_api_origin_use_custom" {
  type        = bool
  description = "Points comply-web at https://<api_domain>; its own approved apply, after the certificate is active"
  default     = false
}

provider "google" {
  project = var.project_id
  region  = var.region
}

module "stack" {
  source                    = "../../modules/comply-stack"
  project_id                = var.project_id
  region                    = var.region
  github_repository         = var.github_repository
  api_image                 = var.api_image
  scan_worker_image         = var.scan_worker_image
  ingestion_image           = var.ingestion_image
  bootstrap_image           = var.bootstrap_image
  operator_tenant_id        = var.operator_tenant_id
  sql_tier                  = "db-custom-2-7680"
  sql_availability_type     = "REGIONAL"
  sql_deletion_protection   = true
  max_connections           = 50
  api_max_instances         = 3
  scan_worker_max_instances = 2
  notification_channels     = var.notification_channels

  # comply-web (RGW-5)
  web_image              = var.web_image
  firebase_api_key       = var.firebase_api_key
  operator_idp_tenant_id = var.operator_idp_tenant_id

  # Custom domains (spec 2026-12-20); each change is its own approved apply.
  web_domain                = var.web_domain
  api_domain                = var.api_domain
  web_api_origin_use_custom = var.web_api_origin_use_custom
}

output "api_uri" {
  value = module.stack.api_uri
}

output "web_uri" {
  value = module.stack.web_uri
}

output "web_public_url" {
  value = module.stack.web_public_url
}

output "api_public_url" {
  value = module.stack.api_public_url
}

output "dlq_subscription_id" {
  value = module.stack.dlq_subscription_id
}

output "bootstrap_job_name" {
  value = module.stack.bootstrap_job_name
}
