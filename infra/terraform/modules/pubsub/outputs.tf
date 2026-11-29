# implements: GCP-03, GCP-04, REL-06
# Short names, which is what the Cloud Monitoring subscription_id and topic_id labels carry.
output "topic_id" {
  value = google_pubsub_topic.commands.name
}

output "subscription_id" {
  value = google_pubsub_subscription.worker.name
}

output "dlq_topic_id" {
  value = google_pubsub_topic.dlq.name
}

output "dlq_subscription_id" {
  value = google_pubsub_subscription.dlq_ops.name
}
