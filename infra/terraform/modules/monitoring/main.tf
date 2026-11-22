# implements: OBS-15
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "max_connections" {
  type = number
}

variable "notification_channels" {
  type    = list(string)
  default = []
}

resource "google_logging_metric" "container_failures" {
  project = var.project_id
  name    = "comply_container_failures"
  filter  = "resource.type=\"cloud_run_revision\" AND log_id(\"run.googleapis.com/varlog/system\") AND severity>=ERROR"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}

resource "google_monitoring_alert_policy" "db_connection_saturation" {
  project               = var.project_id
  display_name          = "comply: Cloud SQL connections above 60% of max_connections"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "num_backends high"
    condition_threshold {
      filter     = "resource.type = \"cloudsql_database\" AND metric.type = \"cloudsql.googleapis.com/database/postgresql/num_backends\""
      comparison = "COMPARISON_GT"
      # ADR-011: the budgeted peak is 36 connections at max_connections 50, so an 80% threshold (40) could never
      # fire inside the budget. 60% (30) is below that peak and warns before saturation.
      threshold_value = floor(var.max_connections * 0.6)
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_MAX"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "cpu" {
  project               = var.project_id
  display_name          = "comply: Cloud Run CPU above 80%"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "cpu utilization p99"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"run.googleapis.com/container/cpu/utilizations\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.8
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_PERCENTILE_99"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "memory" {
  project               = var.project_id
  display_name          = "comply: Cloud Run memory above 85%"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "memory utilization p99"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"run.googleapis.com/container/memory/utilizations\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0.85
      duration        = "300s"
      aggregations {
        alignment_period   = "60s"
        per_series_aligner = "ALIGN_PERCENTILE_99"
      }
    }
  }
}

# Restart alert reads logging.googleapis.com/user/comply_container_failures (log-based metric above).
resource "google_monitoring_alert_policy" "restarts" {
  project               = var.project_id
  display_name          = "comply: Cloud Run container failures or restarts"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "system log errors"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.container_failures.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 2
      duration        = "0s"
      aggregations {
        alignment_period   = "300s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }
}
