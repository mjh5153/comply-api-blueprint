# implements: GCP-03, GCP-04, REL-06
# The scan command topology: the API publishes scan.requested to the commands topic, Pub/Sub pushes it to the worker
# with an OIDC token of the scan identity, a failed delivery is retried with backoff, and a message that fails five
# times lands on the dead-letter topic where an operator subscription holds it for a week.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

data "google_project" "this" {
  project_id = var.project_id
}

locals {
  # The project's Pub/Sub service agent forwards dead letters and acknowledges on the worker subscription.
  pubsub_service_agent = "serviceAccount:service-${data.google_project.this.number}@gcp-sa-pubsub.iam.gserviceaccount.com"
}

resource "google_pubsub_topic" "commands" {
  project = var.project_id
  name    = "comply-scan-commands"
}

resource "google_pubsub_topic" "dlq" {
  project = var.project_id
  name    = "comply-scan-commands-dlq"
}

resource "google_pubsub_subscription" "worker" {
  project              = var.project_id
  name                 = "comply-scan-commands-worker"
  topic                = google_pubsub_topic.commands.name
  ack_deadline_seconds = 60

  retry_policy {
    minimum_backoff = "10s"
    maximum_backoff = "600s"
  }

  dead_letter_policy {
    dead_letter_topic     = google_pubsub_topic.dlq.id
    max_delivery_attempts = 5
  }

  push_config {
    push_endpoint = var.push_endpoint

    oidc_token {
      service_account_email = var.push_service_account_email
      audience              = var.push_audience
    }
  }

  # The subscription IAM member references this subscription, so it cannot be a dependency here.
  depends_on = [
    google_pubsub_topic_iam_member.agent_publishes_dlq,
  ]
}

resource "google_pubsub_subscription" "dlq_ops" {
  project                    = var.project_id
  name                       = "comply-scan-commands-dlq-ops"
  topic                      = google_pubsub_topic.dlq.name
  message_retention_duration = "604800s"
}

resource "google_pubsub_topic_iam_member" "agent_publishes_dlq" {
  project = var.project_id
  topic   = google_pubsub_topic.dlq.name
  role    = "roles/pubsub.publisher"
  member  = local.pubsub_service_agent
}

resource "google_pubsub_subscription_iam_member" "agent_subscribes_worker" {
  project      = var.project_id
  subscription = google_pubsub_subscription.worker.name
  role         = "roles/pubsub.subscriber"
  member       = local.pubsub_service_agent
}

resource "google_pubsub_topic_iam_member" "publisher_publishes_commands" {
  project = var.project_id
  topic   = google_pubsub_topic.commands.name
  role    = "roles/pubsub.publisher"
  member  = "serviceAccount:${var.publisher_service_account_email}"
}
