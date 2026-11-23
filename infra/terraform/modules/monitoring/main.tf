# implements: OBS-15, OBS-17, OBS-18, OBS-28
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

# The ingestion job is short-lived and never scraped: these alerts read the one JSON log entry it writes per check
# (source_check_recorded) and per run (ingestion_run_completed). Cloud Run puts each stdout line in jsonPayload.

# OBS-18: the same request failed on two scheduled checks in a row.
resource "google_monitoring_alert_policy" "source_failing" {
  project               = var.project_id
  display_name          = "comply: source check failed twice in a row"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "consecutive_failures >= 2"
    condition_matched_log {
      filter = "resource.type=\"cloud_run_job\" AND jsonPayload.event=\"source_check_recorded\" AND jsonPayload.consecutive_failures>=2"
      label_extractors = {
        source_id = "EXTRACT(jsonPayload.source_id)"
      }
    }
  }
  alert_strategy {
    notification_rate_limit {
      period = "3600s"
    }
    auto_close = "604800s"
  }
}

# OBS-17: the last non-failed check of a source is older than its freshnessPolicy.
resource "google_monitoring_alert_policy" "source_stale" {
  project               = var.project_id
  display_name          = "comply: source data is stale"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "stale = true"
    condition_matched_log {
      filter = "resource.type=\"cloud_run_job\" AND jsonPayload.event=\"source_check_recorded\" AND jsonPayload.stale=true"
      label_extractors = {
        source_id = "EXTRACT(jsonPayload.source_id)"
      }
    }
  }
  alert_strategy {
    notification_rate_limit {
      period = "3600s"
    }
    auto_close = "604800s"
  }
}

# OBS-28 (human decision 2026-11-23): a fetch rejected by the security policy is a security event (the runner logs
# fetch_policy_rejected with security=true) and is alerted on.
resource "google_monitoring_alert_policy" "fetch_policy_rejected" {
  project               = var.project_id
  display_name          = "comply: fetch rejected by security policy"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "fetch_policy_rejected"
    condition_matched_log {
      filter = "resource.type=\"cloud_run_job\" AND jsonPayload.event=\"fetch_policy_rejected\" AND jsonPayload.security=true"
      label_extractors = {
        source_id = "EXTRACT(jsonPayload.source_id)"
      }
    }
  }
  alert_strategy {
    notification_rate_limit {
      period = "3600s"
    }
    auto_close = "604800s"
  }
}

resource "google_logging_metric" "ingestion_runs_completed" {
  project = var.project_id
  name    = "comply_ingestion_runs_completed"
  filter  = "resource.type=\"cloud_run_job\" AND jsonPayload.event=\"ingestion_run_completed\""
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}

# A job that never runs, or never completes, writes no check entries: this catches it. 84600s (23.5 h) is the
# longest absence window Cloud Monitoring allows; runs are every 8 h.
resource "google_monitoring_alert_policy" "ingestion_absent" {
  project               = var.project_id
  display_name          = "comply: no completed ingestion run for 23.5 hours"
  combiner              = "OR"
  notification_channels = var.notification_channels
  conditions {
    display_name = "ingestion_run_completed absent"
    condition_absent {
      filter   = "resource.type = \"cloud_run_job\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.ingestion_runs_completed.name}\""
      duration = "84600s"
      aggregations {
        alignment_period   = "3600s"
        per_series_aligner = "ALIGN_SUM"
      }
    }
  }
}
