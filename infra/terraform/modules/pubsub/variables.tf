# implements: GCP-03, GCP-04, REL-06
variable "project_id" {
  type = string
}

variable "push_endpoint" {
  type        = string
  description = "The worker's scan-command URL that Pub/Sub pushes each message to"
}

variable "push_service_account_email" {
  type        = string
  description = "Identity Pub/Sub signs the push OIDC token as (the scan service account, which may invoke the worker)"
}

variable "publisher_service_account_email" {
  type        = string
  description = "Identity that publishes scan commands (the API service account)"
}
