# implements: GCP-10, REL-09, TF-08, SEC-21, GCP-02, GCP-06, GCP-03, GCP-04, REL-06, OBS-12, OBS-19, SEC-05, DATA-14, FR-14, DATA-42, SEC-01, SCAN-23, DEC-IDP, GCP-08, RGW-TF-01, RGW-OPS-01, RGW-TF-03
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

variable "bootstrap_image" {
  type        = string
  description = "postgres:16-alpine pinned by digest, for the comply-db-bootstrap job"
}

variable "operator_tenant_id" {
  type        = string
  default     = ""
  description = "The operator's Comply tenant ID; empty until its row exists (P5b deploy step 8)"
}

variable "web_image" {
  type        = string
  description = "The comply-web image (web/Dockerfile), pinned by digest"
}

variable "firebase_api_key" {
  type        = string
  sensitive   = true
  description = "The project's browser API key for Identity Platform sign-in; public in every page, never a secret"
  validation {
    condition     = can(regex("^[A-Za-z0-9_-]{1,128}$", var.firebase_api_key))
    error_message = "firebase_api_key must match ^[A-Za-z0-9_-]{1,128}$ (web/nginx/05-comply-config.sh)."
  }
}

variable "operator_idp_tenant_id" {
  type        = string
  description = "The operators' Identity Platform tenant ID (not the Comply operator_tenant_id UUID)"
  validation {
    condition     = can(regex("^[A-Za-z0-9_-]{1,128}$", var.operator_idp_tenant_id))
    error_message = "operator_idp_tenant_id must match ^[A-Za-z0-9_-]{1,128}$ (web/nginx/05-comply-config.sh)."
  }
}

variable "web_domain" {
  type        = string
  default     = ""
  description = "comply-web's public hostname (Cloud Run domain mapping); empty means no mapping"
  validation {
    condition     = var.web_domain == "" || can(regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$", var.web_domain))
    error_message = "web_domain must be empty or a lower-case hostname, without a scheme, path or trailing dot."
  }
}

variable "api_domain" {
  type        = string
  default     = ""
  description = "comply-api's public hostname (Cloud Run domain mapping); empty means no mapping"
  validation {
    condition     = var.api_domain == "" || can(regex("^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$", var.api_domain))
    error_message = "api_domain must be empty or a lower-case hostname, without a scheme, path or trailing dot."
  }
}

variable "web_api_origin_use_custom" {
  type        = bool
  default     = false
  description = "Points comply-web at https://<api_domain>; turn on in its own apply, once that certificate is active"
}

variable "ai_proposals_enabled" {
  type        = bool
  default     = false
  description = "Turns on the AI proposal endpoints and the API's Vertex AI access; each change is its own approved apply"
}

variable "ai_model_id" {
  type        = string
  default     = ""
  description = "The Vertex AI model ID for AI proposals; required when ai_proposals_enabled"
  validation {
    condition     = var.ai_model_id == "" || can(regex("^[a-z0-9][a-z0-9.-]{0,99}$", var.ai_model_id))
    error_message = "ai_model_id must be empty or a Vertex AI model ID such as gemini-x.y-flash."
  }
}

variable "ai_vertex_location" {
  type        = string
  default     = ""
  description = "The Vertex AI location for AI proposals; empty means var.region. Gemini 3.x models need global."
  validation {
    condition     = var.ai_vertex_location == "" || can(regex("^(global|[a-z]+-[a-z]+[0-9]+)$", var.ai_vertex_location))
    error_message = "ai_vertex_location must be empty, global or a Vertex AI region such as us-central1."
  }
}

variable "ai_cost_input_micros_per_1k" {
  type        = number
  default     = null
  description = "Recorded cost per 1,000 input tokens, in micro-dollars; required when ai_proposals_enabled (no default, RGW-TF-03)"
  validation {
    condition     = var.ai_cost_input_micros_per_1k == null || try(var.ai_cost_input_micros_per_1k >= 0 && floor(var.ai_cost_input_micros_per_1k) == var.ai_cost_input_micros_per_1k, false)
    error_message = "ai_cost_input_micros_per_1k must be unset or a whole number of micro-dollars, 0 or more."
  }
}

variable "ai_cost_output_micros_per_1k" {
  type        = number
  default     = null
  description = "Recorded cost per 1,000 output tokens, in micro-dollars; required when ai_proposals_enabled (no default, RGW-TF-03)"
  validation {
    condition     = var.ai_cost_output_micros_per_1k == null || try(var.ai_cost_output_micros_per_1k >= 0 && floor(var.ai_cost_output_micros_per_1k) == var.ai_cost_output_micros_per_1k, false)
    error_message = "ai_cost_output_micros_per_1k must be unset or a whole number of micro-dollars, 0 or more."
  }
}

variable "allow_sample_draft" {
  type        = bool
  default     = false
  description = "Lets the comply-db-bootstrap job's sample-draft step run (dev only, RGW-5)"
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

variable "dlq_alert_threshold" {
  type        = number
  default     = 0
  description = "Dead-lettered scan commands above which the alert fires (any dead letter, held for five minutes)"
}

variable "unacked_age_alert_seconds" {
  type        = number
  default     = 600
  description = "Age in seconds of the oldest unacknowledged scan command above which the alert fires"
}

variable "outbox_age_alert_seconds" {
  type        = number
  default     = 120
  description = "Age in seconds of the oldest unpublished outbox event above which the alert fires"
}

# Fixed audiences (D1): a service's own URL cannot appear in its own env without a Terraform cycle, so each caller
# signs for a fixed audience that the service lists in custom_audiences and checks in the application.
variable "scheduler_audience" {
  type        = string
  default     = "comply-api-scheduler"
  description = "Audience of the Cloud Scheduler OIDC token that the API verifies (TB6)"
}

variable "push_audience" {
  type        = string
  default     = "comply-scan-worker-push"
  description = "Audience of the Pub/Sub push OIDC token that the worker verifies (TB5)"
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
    "comply-db-admin-credential"     = ["bootstrap"]
    "comply-db-api-credential"       = ["api", "bootstrap"]
    "comply-db-migrator-credential"  = ["api", "bootstrap"]
    "comply-db-relay-credential"     = ["api", "bootstrap"]
    "comply-db-disposer-credential"  = ["api", "bootstrap"]
    "comply-db-publisher-credential" = ["api", "bootstrap"]
    "comply-db-worker-credential"    = ["scan", "bootstrap"]
    "comply-db-ingestion-credential" = ["ingestion", "bootstrap"]
    "comply-tenant-ref-key"          = ["api", "scan"]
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

# Ingress and invoker IAM (P5b, D2): the API uses INGRESS_TRAFFIC_ALL and turns Cloud Run's invoker check off, because tenant
# users hold Identity Platform ID tokens, which Cloud Run's invoker check cannot accept. The API authenticates every
# caller itself (BearerAuthenticationFilter): tenants by Identity Platform, the scheduler by its OIDC audience and
# email. No role is bound to allUsers or allAuthenticatedUsers. The worker keeps its invoker check.
# Actuator (health, info, prometheus) listens on the internal management port (COMPLY_MANAGEMENT_PORT, default 8081),
# which Cloud Run does not route; the startup and liveness probes use /readyz and /livez on the serving port.
data "google_project" "this" {
  project_id = var.project_id
}

locals {
  # Cloud Run's deterministic URL (<service>-<project number>.<region>.run.app), known before comply-web exists, so
  # the API's CORS allow-list and the web service can be created in one apply; module.web checks it after apply.
  web_origin = "https://comply-web-${data.google_project.this.number}.${var.region}.run.app"
  # The custom hostnames (spec 2026-12-20 custom domain): empty unless set, so the run.app URLs keep working.
  custom_web_origin = var.web_domain == "" ? "" : "https://${var.web_domain}"
  api_public_origin = var.api_domain == "" ? module.api.uri : "https://${var.api_domain}"
}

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
  custom_audiences      = [var.scheduler_audience]
  invoker_iam_disabled  = true
  env = {
    SPRING_PROFILES_ACTIVE = "prod"
    COMPLY_DB_URL          = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_DB_USER         = "comply_api"
    COMPLY_MIGRATOR_USER   = "comply_migrator"
    # The outbox relay's own small pool logs in as comply_relay (REL-09); its password is a secret reference below.
    COMPLY_RELAY_DB_URL      = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_RELAY_DB_USERNAME = "comply_relay"
    # The retention run's own login, comply_disposer (a member of data_disposer; DEC-DISPOSER-ROLE). It uses the same
    # database address as the relay, and its password is a secret reference below.
    COMPLY_DISPOSER_DB_URL      = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_DISPOSER_DB_USERNAME = "comply_disposer"
    COMPLY_PUBSUB_PROJECT       = var.project_id
    # The scheduler's OIDC token (TB6): its audience and identity, checked by the API on the three internal routes.
    COMPLY_SCHEDULER_AUDIENCE = var.scheduler_audience
    COMPLY_SCHEDULER_EMAIL    = module.iam.emails["scheduler"]
    # Tenant sign-in (DEC-IDP): Identity Platform ID tokens issued for this project.
    COMPLY_IDP_PROJECT_ID = var.project_id
    # The operator tenant (P5a): set at deployment once its row exists; empty means no caller is the operator.
    COMPLY_OPERATOR_TENANT_ID = var.operator_tenant_id
    # The publisher's own login (docs/runbooks/review-publish.md); its password is a secret reference below.
    COMPLY_PUBLISHER_DB_URL  = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_PUBLISHER_DB_USER = "comply_publisher"
    # The workbench's origins (RGW spec section 1 decision 2): the custom one when set, and always the run.app one.
    COMPLY_WEB_ORIGINS = join(",", compact([local.custom_web_origin, local.web_origin]))
    # AI proposals (RGW spec section 1 decision 3): off unless an approved apply turns them on.
    COMPLY_AI_PROPOSALS_ENABLED = tostring(var.ai_proposals_enabled)
    COMPLY_AI_VERTEX_PROJECT    = var.project_id
    COMPLY_AI_VERTEX_LOCATION   = coalesce(var.ai_vertex_location, var.region)
    COMPLY_AI_VERTEX_MODEL_ID   = var.ai_model_id
    # With AI off nothing is priced, so the rates are 0; with it on, the precondition below requires both (RGW-TF-03).
    COMPLY_AI_COST_INPUT_MICROS_PER_1K  = var.ai_proposals_enabled ? tostring(coalesce(var.ai_cost_input_micros_per_1k, 0)) : "0"
    COMPLY_AI_COST_OUTPUT_MICROS_PER_1K = var.ai_proposals_enabled ? tostring(coalesce(var.ai_cost_output_micros_per_1k, 0)) : "0"
  }
  # The migrator credential reaches the API only as a Secret Manager reference (never as a plain env value), and the
  # login is distinct from COMPLY_DB_USER. Flyway currently runs at API startup (Task 12), hence this wiring.
  # TRACK (Task 12): a request-serving runtime holding migrator credentials is a known smell; separating migration
  # into a one-off Cloud Run job is deferred and is not redesigned here.
  env_from_sm = {
    COMPLY_DB_PASSWORD           = module.secrets.ids["comply-db-api-credential"]
    COMPLY_MIGRATOR_PASSWORD     = module.secrets.ids["comply-db-migrator-credential"]
    COMPLY_TENANT_REF_KEY        = module.secrets.ids["comply-tenant-ref-key"]
    COMPLY_RELAY_DB_PASSWORD     = module.secrets.ids["comply-db-relay-credential"]
    COMPLY_DISPOSER_DB_PASSWORD  = module.secrets.ids["comply-db-disposer-credential"]
    COMPLY_PUBLISHER_DB_PASSWORD = module.secrets.ids["comply-db-publisher-credential"]
  }
}

# The API calls Vertex AI as its own service account only while AI proposals are on.
resource "google_project_iam_member" "api_uses_vertex_ai" {
  count   = var.ai_proposals_enabled ? 1 : 0
  project = var.project_id
  role    = "roles/aiplatform.user"
  member  = "serviceAccount:${module.iam.emails["api"]}"

  lifecycle {
    precondition {
      condition     = var.ai_model_id != ""
      error_message = "ai_proposals_enabled needs ai_model_id."
    }
    precondition {
      condition     = var.ai_vertex_location != ""
      error_message = "ai_proposals_enabled needs ai_vertex_location (no fallback to the region, RGW-TF-03)."
    }
    precondition {
      condition     = var.ai_cost_input_micros_per_1k != null && var.ai_cost_output_micros_per_1k != null
      error_message = "ai_proposals_enabled needs ai_cost_input_micros_per_1k and ai_cost_output_micros_per_1k."
    }
  }
}

module "web" {
  source                = "../cloudrun-web"
  project_id            = var.project_id
  region                = var.region
  image                 = var.web_image
  service_account_email = module.iam.emails["web"]
  origin                = local.web_origin
  env = {
    COMPLY_API_ORIGIN         = var.web_api_origin_use_custom ? local.api_public_origin : module.api.uri
    COMPLY_FIREBASE_API_KEY   = var.firebase_api_key
    COMPLY_OPERATOR_TENANT_ID = var.operator_idp_tenant_id
  }
}

# Custom hostnames (spec 2026-12-20 custom domain). Google issues each certificate once the hostname's CNAME points at
# ghs.googlehosted.com and the domain is verified for the account that applies (runbook, "Custom domains").
resource "google_cloud_run_domain_mapping" "web" {
  count    = var.web_domain == "" ? 0 : 1
  project  = var.project_id
  location = var.region
  name     = var.web_domain
  metadata {
    namespace = var.project_id
  }
  spec {
    route_name = module.web.name
  }
}

resource "google_cloud_run_domain_mapping" "api" {
  count    = var.api_domain == "" ? 0 : 1
  project  = var.project_id
  location = var.region
  name     = var.api_domain
  metadata {
    namespace = var.project_id
  }
  spec {
    route_name = module.api.name
  }
}

resource "terraform_data" "web_api_origin_check" {
  lifecycle {
    precondition {
      condition     = !var.web_api_origin_use_custom || var.api_domain != ""
      error_message = "web_api_origin_use_custom needs api_domain."
    }
  }
}

# Worker: INGRESS_TRAFFIC_INTERNAL_ONLY. The only invoker grant is the scan identity's, which Pub/Sub's push
# subscription presents as an OIDC token for var.push_audience (module.pubsub below); the worker verifies it too.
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
  custom_audiences      = [var.push_audience]
  env = {
    SPRING_PROFILES_ACTIVE = "prod"
    COMPLY_DB_URL          = "jdbc:postgresql://${module.cloudsql.private_ip}:5432/comply?sslmode=require"
    COMPLY_DB_USER         = "comply_worker"
    # The Pub/Sub push token (TB5): its audience and the push identity.
    COMPLY_PUSH_AUDIENCE = var.push_audience
    COMPLY_PUSH_EMAIL    = module.iam.emails["scan"]
  }
  env_from_sm = {
    COMPLY_DB_PASSWORD    = module.secrets.ids["comply-db-worker-credential"]
    COMPLY_TENANT_REF_KEY = module.secrets.ids["comply-tenant-ref-key"]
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

# The database bootstrap job (P5b): creates the logins and the tenant rows from inside the VPC, one step per execution
# (gcloud run jobs execute comply-db-bootstrap --args=<step>). It is never scheduled. Passwords reach it only as
# Secret Manager references, and db-bootstrap.sh never prints one.
module "bootstrap_job" {
  source                = "../cloudrun-job"
  project_id            = var.project_id
  region                = var.region
  name                  = "comply-db-bootstrap"
  image                 = var.bootstrap_image
  service_account_email = module.iam.emails["bootstrap"]
  subnetwork_id         = module.network.subnetwork_id
  command               = ["/bin/sh", "-c", file("${path.module}/db-bootstrap.sh"), "db-bootstrap"]
  env = {
    COMPLY_DB_HOST = module.cloudsql.private_ip
    PGSSLMODE      = "require"
    # Only the sample-draft step reads it (RGW-5, dev only).
    COMPLY_ALLOW_SAMPLE_DRAFT = tostring(var.allow_sample_draft)
  }
  env_from_sm = {
    COMPLY_DB_ADMIN_PASSWORD     = module.secrets.ids["comply-db-admin-credential"]
    COMPLY_MIGRATOR_PASSWORD     = module.secrets.ids["comply-db-migrator-credential"]
    COMPLY_API_DB_PASSWORD       = module.secrets.ids["comply-db-api-credential"]
    COMPLY_WORKER_DB_PASSWORD    = module.secrets.ids["comply-db-worker-credential"]
    COMPLY_INGESTION_DB_PASSWORD = module.secrets.ids["comply-db-ingestion-credential"]
    COMPLY_RELAY_DB_PASSWORD     = module.secrets.ids["comply-db-relay-credential"]
    COMPLY_DISPOSER_DB_PASSWORD  = module.secrets.ids["comply-db-disposer-credential"]
    COMPLY_PUBLISHER_DB_PASSWORD = module.secrets.ids["comply-db-publisher-credential"]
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

module "pubsub" {
  source                          = "../pubsub"
  project_id                      = var.project_id
  push_endpoint                   = "${module.scan_worker.uri}/internal/pubsub/scan-commands"
  push_service_account_email      = module.iam.emails["scan"]
  push_audience                   = var.push_audience
  publisher_service_account_email = module.iam.emails["api"]
  depends_on                      = [module.services]
}

# The push subscription calls the worker as the scan identity.
resource "google_cloud_run_v2_service_iam_member" "scan_invokes_worker" {
  project  = var.project_id
  location = var.region
  name     = module.scan_worker.name
  role     = "roles/run.invoker"
  member   = "serviceAccount:${module.iam.emails["scan"]}"
}

# The outbox drain (DEC-RELAY): once a minute the scheduler asks the API to publish any outbox event the fast path
# missed. The call carries an OIDC token of the scheduler identity, which may invoke the API service and nothing else.
resource "google_cloud_scheduler_job" "outbox_drain" {
  project   = var.project_id
  region    = var.region
  name      = "comply-outbox-drain"
  schedule  = "* * * * *"
  time_zone = "Etc/UTC"

  retry_config {
    retry_count = 0
  }

  http_target {
    http_method = "POST"
    uri         = "${module.api.uri}/internal/outbox/drain"

    oidc_token {
      service_account_email = module.iam.emails["scheduler"]
      audience              = var.scheduler_audience
    }
  }

  depends_on = [module.services]
}

# The retention run (DEC-DISPOSER-ROLE): once a day the scheduler asks the API to apply the disposition policies and
# advance tenant deletions. Same OIDC identity as the outbox drain.
resource "google_cloud_scheduler_job" "disposition_run" {
  project   = var.project_id
  region    = var.region
  name      = "comply-disposition-run"
  schedule  = "17 3 * * *"
  time_zone = "Etc/UTC"

  retry_config {
    retry_count = 0
  }

  http_target {
    http_method = "POST"
    uri         = "${module.api.uri}/internal/disposition/run"

    oidc_token {
      service_account_email = module.iam.emails["scheduler"]
      audience              = var.scheduler_audience
    }
  }

  depends_on = [module.services]
}

# implements: DATA-42
# The derived-state check: once a day the scheduler asks the API whether current_published still agrees with the
# publication record and how old each catalog source's last success is. Same OIDC identity as the retention run.
resource "google_cloud_scheduler_job" "derived_state_check" {
  project   = var.project_id
  region    = var.region
  name      = "comply-derived-state-check"
  schedule  = "47 3 * * *"
  time_zone = "Etc/UTC"

  retry_config {
    retry_count = 0
  }

  http_target {
    http_method = "POST"
    uri         = "${module.api.uri}/internal/derived-state/check"

    oidc_token {
      service_account_email = module.iam.emails["scheduler"]
      audience              = var.scheduler_audience
    }
  }

  depends_on = [module.services]
}

resource "google_cloud_run_v2_service_iam_member" "scheduler_invokes_api" {
  project  = var.project_id
  location = var.region
  name     = module.api.name
  role     = "roles/run.invoker"
  member   = "serviceAccount:${module.iam.emails["scheduler"]}"
}

# Scan command alerts (OBS-12, OBS-19). The same notification channels as the platform alerts.
resource "google_monitoring_alert_policy" "scan_command_dead_letters" {
  project               = var.project_id
  display_name          = "comply: scan command dead letters"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "dead-lettered scan commands"
    condition_threshold {
      filter          = "resource.type = \"pubsub_subscription\" AND resource.labels.subscription_id = \"${module.pubsub.subscription_id}\" AND metric.type = \"pubsub.googleapis.com/subscription/dead_letter_message_count\""
      comparison      = "COMPARISON_GT"
      threshold_value = var.dlq_alert_threshold
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MAX"
      }
    }
  }
  depends_on = [module.services]
}

resource "google_monitoring_alert_policy" "scan_command_oldest_unacked" {
  project               = var.project_id
  display_name          = "comply: scan command oldest unacked age"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "oldest unacknowledged scan command"
    condition_threshold {
      filter          = "resource.type = \"pubsub_subscription\" AND resource.labels.subscription_id = \"${module.pubsub.subscription_id}\" AND metric.type = \"pubsub.googleapis.com/subscription/oldest_unacked_message_age\""
      comparison      = "COMPARISON_GT"
      threshold_value = var.unacked_age_alert_seconds
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MAX"
      }
    }
  }
  depends_on = [module.services]
}

# The API exports comply.outbox.oldest_unpublished_age (seconds) through the OTLP pipeline, so it appears as a custom
# metric under workload.googleapis.com.
resource "google_monitoring_alert_policy" "outbox_oldest_unpublished" {
  project               = var.project_id
  display_name          = "comply: outbox oldest unpublished age"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "oldest unpublished outbox event"
    condition_threshold {
      filter          = "resource.type = \"generic_task\" AND metric.type = \"workload.googleapis.com/comply.outbox.oldest_unpublished_age\""
      comparison      = "COMPARISON_GT"
      threshold_value = var.outbox_age_alert_seconds
      duration        = "120s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MAX"
      }
    }
  }
  depends_on = [module.services]
}

module "monitoring" {
  source                = "../monitoring"
  project_id            = var.project_id
  max_connections       = var.max_connections
  notification_channels = var.notification_channels
  depends_on            = [module.services]
}

module "operations_monitoring" {
  source                = "../operations-monitoring"
  project_id            = var.project_id
  notification_channels = var.notification_channels
  depends_on            = [module.services]
}

output "api_uri" {
  value = module.api.uri
}

output "web_uri" {
  value = module.web.uri
}

output "web_public_url" {
  value = var.web_domain == "" ? module.web.uri : local.custom_web_origin
}

output "api_public_url" {
  value = local.api_public_origin
}

output "dlq_subscription_id" {
  value = module.pubsub.dlq_subscription_id
}

output "bootstrap_job_name" {
  value = module.bootstrap_job.name
}
