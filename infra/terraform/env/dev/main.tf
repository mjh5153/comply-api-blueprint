# implements: GCP-10, REL-09, TF-08, RGW-TF-01, RGW-TF-03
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

variable "ai_proposals_enabled" {
  type        = bool
  description = "Turns on the AI proposal endpoints and the API's Vertex AI access; each change is its own approved apply"
  default     = false
}

variable "ai_model_id" {
  type        = string
  description = "The Vertex AI model ID for AI proposals; required when ai_proposals_enabled. Last used: gemini-3.1-flash-lite (2026-12-13, RGW-5 evidence section 9)"
  default     = ""
}

variable "ai_vertex_location" {
  type        = string
  description = "The Vertex AI location for AI proposals; required when ai_proposals_enabled. Gemini 3.x models need global. Last used: global (2026-12-13, RGW-5 evidence section 9)"
  default     = ""
}

variable "ai_cost_input_micros_per_1k" {
  type        = number
  description = "Recorded cost per 1,000 input tokens, in micro-dollars; required when ai_proposals_enabled. Last used: 250 (2026-12-13, gemini-3.1-flash-lite list price, RGW-5 evidence section 9)"
  default     = null
}

variable "ai_cost_output_micros_per_1k" {
  type        = number
  description = "Recorded cost per 1,000 output tokens, in micro-dollars; required when ai_proposals_enabled. Last used: 1500 (2026-12-13, gemini-3.1-flash-lite list price, RGW-5 evidence section 9)"
  default     = null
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
  sql_tier                  = "db-custom-1-3840"
  sql_availability_type     = "ZONAL"
  sql_deletion_protection   = false
  max_connections           = 50
  api_max_instances         = 1
  scan_worker_max_instances = 1

  # comply-web (RGW-5)
  web_image              = var.web_image
  firebase_api_key       = var.firebase_api_key
  operator_idp_tenant_id = var.operator_idp_tenant_id

  # Custom domains (spec 2026-12-20); each change is its own approved apply.
  web_domain                = var.web_domain
  api_domain                = var.api_domain
  web_api_origin_use_custom = var.web_api_origin_use_custom

  # Each change to the five AI settings is its own approved apply (RGW-5).
  ai_proposals_enabled         = var.ai_proposals_enabled
  ai_model_id                  = var.ai_model_id
  ai_vertex_location           = var.ai_vertex_location
  ai_cost_input_micros_per_1k  = var.ai_cost_input_micros_per_1k
  ai_cost_output_micros_per_1k = var.ai_cost_output_micros_per_1k
  allow_sample_draft           = true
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
