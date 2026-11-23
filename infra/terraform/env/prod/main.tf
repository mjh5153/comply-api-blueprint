# implements: GCP-10, REL-09, TF-08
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

variable "notification_channels" {
  type    = list(string)
  default = []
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
  sql_tier                  = "db-custom-2-7680"
  sql_availability_type     = "REGIONAL"
  sql_deletion_protection   = true
  max_connections           = 50
  api_max_instances         = 3
  scan_worker_max_instances = 2
  notification_channels     = var.notification_channels
}
