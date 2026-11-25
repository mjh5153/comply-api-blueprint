# implements: GCP-10, REL-09, TF-08, SEC-21, GCP-02, GCP-06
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

variable "sql_tier" {
  type = string
}

variable "sql_availability_type" {
  type = string
}

variable "sql_deletion_protection" {
  type        = bool
  description = "Cloud SQL deletion_protection_enabled: true in prod, false in dev"
}

variable "max_connections" {
  type = number
}

variable "api_max_instances" {
  type = number
}

variable "scan_worker_max_instances" {
  type = number
}

variable "notification_channels" {
  type    = list(string)
  default = []
}

module "services" {
  source     = "../project-services"
  project_id = var.project_id
}

module "iam" {
  source     = "../iam"
  project_id = var.project_id
  depends_on = [module.services]
}

module "wif" {
  source              = "../wif-github"
  project_id          = var.project_id
  github_repository   = var.github_repository
  deploy_account_name = module.iam.deploy_account_name
}

module "registry" {
  source     = "../artifact-registry"
  project_id = var.project_id
  region     = var.region
  depends_on = [module.services]

  deploy_account_email = module.iam.deploy_account_email
}

module "secrets" {
  source                 = "../secrets"
  project_id             = var.project_id
  service_account_emails = module.iam.emails
  accessors = {
    "comply-db-api-credential"       = ["api"]
    "comply-db-migrator-credential"  = ["api"]
    "comply-db-worker-credential"    = ["scan"]
    "comply-db-ingestion-credential" = ["ingestion"]
    "comply-tenant-ref-key"          = ["api"]
  }
  depends_on = [module.services]
}

module "network" {
  source     = "../network"
  project_id = var.project_id
  region     = var.region
  depends_on = [module.services]
}

module "cloudsql" {
  source            = "../cloudsql"
  project_id        = var.project_id
  region            = var.region
  network_id        = module.network.network_id
  tier              = var.sql_tier
  availability_type = var.sql_availability_type
  max_connections   = var.max_connections

  deletion_protection_enabled = var.sql_deletion_protection
  depends_on                  = [module.network]
}

# Ingress and invoker IAM (TRACK, Task 12): the API uses INGRESS_TRAFFIC_ALL and this baseline binds no invoker
# role (no allUsers), so callers need roles/run.invoker granted at deploy time. The app authenticates tenants itself.
# Actuator (health, info, prometheus) listens on the internal management port (COMPLY_MANAGEMENT_PORT, default 8081),
# which Cloud Run does not route; the startup and liveness probes use /readyz and /livez on the serving port.
module "api" {
  source                = "../cloudrun-service"
  project_id            = var.project_id
  region                = var.region
  name                  = "comply-api"
  image                 = var.api_image
  service_account_email = module.iam.emails["api"]
  subnetwork_id         = module.network.subnetwork_id
  max_instances         = var.api_max_instances
  max_concurrency       = 20
  env = {
    SPRING_PROFILES_ACTIVE = "prod"
    COMPLY_DB_URL          = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_DB_USER         = "comply_api"
    COMPLY_MIGRATOR_USER   = "comply_migrator"
  }
  # The migrator credential reaches the API only as a Secret Manager reference (never as a plain env value), and the
  # login is distinct from COMPLY_DB_USER. Flyway currently runs at API startup (Task 12), hence this wiring.
  # TRACK (Task 12): a request-serving runtime holding migrator credentials is a known smell; separating migration
  # into a one-off Cloud Run job is deferred and is not redesigned here.
  env_from_sm = {
    COMPLY_DB_PASSWORD       = module.secrets.ids["comply-db-api-credential"]
    COMPLY_MIGRATOR_PASSWORD = module.secrets.ids["comply-db-migrator-credential"]
    COMPLY_TENANT_REF_KEY    = module.secrets.ids["comply-tenant-ref-key"]
  }
}

# Worker: INGRESS_TRAFFIC_INTERNAL_ONLY, and no invoker IAM binding is created here either.
module "scan_worker" {
  source                = "../cloudrun-service"
  project_id            = var.project_id
  region                = var.region
  name                  = "comply-scan-worker"
  image                 = var.scan_worker_image
  service_account_email = module.iam.emails["scan"]
  subnetwork_id         = module.network.subnetwork_id
  max_instances         = var.scan_worker_max_instances
  max_concurrency       = 8
  ingress               = "INGRESS_TRAFFIC_INTERNAL_ONLY"
  env = {
    SPRING_PROFILES_ACTIVE = "prod"
    COMPLY_DB_URL          = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_DB_USER         = "comply_worker"
  }
  env_from_sm = {
    COMPLY_DB_PASSWORD = module.secrets.ids["comply-db-worker-credential"]
  }
}

module "raw_bucket" {
  source       = "../gcs-raw"
  project_id   = var.project_id
  region       = var.region
  name         = "${var.project_id}-comply-raw"
  writer_email = module.iam.emails["ingestion"]
  depends_on   = [module.services]
}

# The ingestion job: no ingress at all (it is started through the Admin API by the scheduler).
module "ingestion_job" {
  source                = "../cloudrun-job"
  project_id            = var.project_id
  region                = var.region
  name                  = "comply-ingestion"
  image                 = var.ingestion_image
  service_account_email = module.iam.emails["ingestion"]
  subnetwork_id         = module.network.subnetwork_id
  env = {
    COMPLY_DB_URL     = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_DB_USER    = "comply_ingestion"
    COMPLY_RAW_BUCKET = module.raw_bucket.name
  }
  env_from_sm = {
    COMPLY_DB_PASSWORD = module.secrets.ids["comply-db-ingestion-credential"]
  }
}

module "ingestion_schedule" {
  source                = "../scheduler"
  project_id            = var.project_id
  region                = var.region
  job_name              = module.ingestion_job.name
  service_account_email = module.iam.emails["scheduler"]
  depends_on            = [module.services]
}

module "monitoring" {
  source                = "../monitoring"
  project_id            = var.project_id
  max_connections       = var.max_connections
  notification_channels = var.notification_channels
  depends_on            = [module.services]
}
