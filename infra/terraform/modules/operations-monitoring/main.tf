# implements: DEC-LOG-METRICS, OBS-20, OBS-21, OBS-22, OBS-23, OBS-24, AC-17
# Alerts on log-based metrics from the services' structured events: there is no OTLP metrics pipeline yet.
terraform {
  required_providers {
    google = { source = "hashicorp/google" }
  }
}

variable "project_id" {
  type = string
}

variable "notification_channels" {
  type    = list(string)
  default = []
}

variable "runbook_url" {
  type    = string
  default = "https://github.com/mjh5153/comply-api-blueprint/blob/main/docs/runbooks/operations.md"
}

resource "google_logging_metric" "scan_duration" {
  project         = var.project_id
  name            = "comply_scan_duration_ms"
  filter          = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"scan_completed\" AND jsonPayload.outcome=\"COMPLETED\""
  value_extractor = "EXTRACT(jsonPayload.duration_ms)"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
    unit        = "ms"
  }
  bucket_options {
    exponential_buckets {
      num_finite_buckets = 40
      growth_factor      = 1.4
      scale              = 10
    }
  }
}

resource "google_logging_metric" "scans_terminal" {
  project = var.project_id
  name    = "comply_scans_terminal"
  filter  = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"scan_completed\""
  label_extractors = {
    outcome = "EXTRACT(jsonPayload.outcome)"
  }
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
    labels {
      key        = "outcome"
      value_type = "STRING"
    }
  }
}

resource "google_logging_metric" "scan_cost" {
  project         = var.project_id
  name            = "comply_scan_cost_micros"
  filter          = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"scan_completed\""
  value_extractor = "EXTRACT(jsonPayload.cost_micros)"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
  }
  bucket_options {
    exponential_buckets {
      num_finite_buckets = 30
      growth_factor      = 2
      scale              = 1
    }
  }
}

resource "google_logging_metric" "scans_over_budget" {
  project = var.project_id
  name    = "comply_scans_over_budget"
  filter  = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"scan_completed\" AND jsonPayload.over_budget=true"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}

resource "google_logging_metric" "db_pool_usage" {
  project         = var.project_id
  name            = "comply_db_pool_usage_pct"
  filter          = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"db_pool_usage\""
  value_extractor = "EXTRACT(jsonPayload.usage_pct)"
  label_extractors = {
    pool = "EXTRACT(jsonPayload.pool)"
  }
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
    unit        = "%"
    labels {
      key        = "pool"
      value_type = "STRING"
    }
  }
  bucket_options {
    linear_buckets {
      num_finite_buckets = 20
      width              = 5
      offset             = 0
    }
  }
}

resource "google_logging_metric" "model_throttled" {
  project = var.project_id
  name    = "comply_model_throttled"
  filter  = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"model_throttled\""
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "INT64"
  }
}

resource "google_logging_metric" "catalog_age" {
  project         = var.project_id
  name            = "comply_catalog_stalest_age_seconds"
  filter          = "resource.type=\"cloud_run_revision\" AND jsonPayload.event=\"derived_state_checked\""
  value_extractor = "EXTRACT(jsonPayload.stalest_age_seconds)"
  metric_descriptor {
    metric_kind = "DELTA"
    value_type  = "DISTRIBUTION"
    unit        = "s"
  }
  bucket_options {
    exponential_buckets {
      num_finite_buckets = 30
      growth_factor      = 2
      scale              = 60
    }
  }
}

resource "google_monitoring_alert_policy" "scan_latency_p95" {
  project               = var.project_id
  display_name          = "comply: scan p95 accept-to-COMPLETED above 30 s (OBS-20)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-20-scan-latency"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "scan p95 > 30 s for 15 min"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.scan_duration.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 30000
      duration        = "900s"
      aggregations {
        alignment_period     = "300s"
        per_series_aligner   = "ALIGN_PERCENTILE_95"
        cross_series_reducer = "REDUCE_MAX"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "scan_failure_rate" {
  project               = var.project_id
  display_name          = "comply: more than 1% of scans failed or expired (OBS-21)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-21-scan-failures"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "failed / terminal > 1% over 15 min"
    condition_threshold {
      filter             = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.scans_terminal.name}\" AND metric.label.outcome = one_of(\"FAILED_PERMANENT\", \"EXPIRED\")"
      denominator_filter = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.scans_terminal.name}\""
      comparison         = "COMPARISON_GT"
      threshold_value    = 0.01
      duration           = "0s"
      aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_SUM"
      }
      denominator_aggregations {
        alignment_period     = "900s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "db_pool_usage" {
  project               = var.project_id
  display_name          = "comply: a database pool above 80% for 5 min (OBS-22)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-22-pool-saturation"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "pool usage > 80% for 5 min"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.db_pool_usage.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 80
      duration        = "300s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_PERCENTILE_99"
        cross_series_reducer = "REDUCE_MAX"
        group_by_fields      = ["metric.label.pool"]
      }
    }
  }
}

resource "google_monitoring_alert_policy" "model_throttled" {
  project               = var.project_id
  display_name          = "comply: model throttling in every minute for 5 min (OBS-23)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-23-model-throttling"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "model_throttled present for 5 min"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.model_throttled.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "300s"
      aggregations {
        alignment_period     = "60s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }
}

resource "google_monitoring_alert_policy" "scan_over_budget" {
  project               = var.project_id
  display_name          = "comply: a scan went over its cost budget (OBS-24)"
  combiner              = "OR"
  notification_channels = var.notification_channels
  documentation {
    content   = "Runbook: ${var.runbook_url}#obs-24-over-budget"
    mime_type = "text/markdown"
  }
  conditions {
    display_name = "over-budget scan in the last hour"
    condition_threshold {
      filter          = "resource.type = \"cloud_run_revision\" AND metric.type = \"logging.googleapis.com/user/${google_logging_metric.scans_over_budget.name}\""
      comparison      = "COMPARISON_GT"
      threshold_value = 0
      duration        = "0s"
      aggregations {
        alignment_period     = "3600s"
        per_series_aligner   = "ALIGN_SUM"
        cross_series_reducer = "REDUCE_SUM"
      }
    }
  }
}

locals {
  log_metric = "logging.googleapis.com/user"
}

resource "google_monitoring_dashboard" "operations" {
  project = var.project_id
  dashboard_json = jsonencode({
    displayName = "comply: operations"
    mosaicLayout = {
      columns = 12
      tiles = [
        { xPos = 0, yPos = 0, width = 6, height = 4, widget = {
          title = "Scan latency p50 and p95"
          xyChart = { dataSets = [
            { timeSeriesQuery = { timeSeriesFilter = {
              filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.scan_duration.name}\""
              aggregation = { alignmentPeriod = "300s", perSeriesAligner = "ALIGN_PERCENTILE_50" } } } },
            { timeSeriesQuery = { timeSeriesFilter = {
              filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.scan_duration.name}\""
              aggregation = { alignmentPeriod = "300s", perSeriesAligner = "ALIGN_PERCENTILE_95" } } } }
          ] } } },
        { xPos = 6, yPos = 0, width = 6, height = 4, widget = {
          title = "Scan failure rate"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.scans_terminal.name}\""
            aggregation = { alignmentPeriod = "900s", perSeriesAligner = "ALIGN_SUM", crossSeriesReducer = "REDUCE_SUM", groupByFields = ["metric.label.outcome"] } } } }] } } },
        { xPos = 0, yPos = 4, width = 6, height = 4, widget = {
          title = "DB pool usage"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.db_pool_usage.name}\""
            aggregation = { alignmentPeriod = "60s", perSeriesAligner = "ALIGN_PERCENTILE_99", crossSeriesReducer = "REDUCE_MAX", groupByFields = ["metric.label.pool"] } } } }] } } },
        { xPos = 6, yPos = 4, width = 6, height = 4, widget = {
          title = "Model throttling"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.model_throttled.name}\""
            aggregation = { alignmentPeriod = "60s", perSeriesAligner = "ALIGN_SUM", crossSeriesReducer = "REDUCE_SUM" } } } }] } } },
        { xPos = 0, yPos = 8, width = 4, height = 4, widget = {
          title = "Cost per scan"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.scan_cost.name}\""
            aggregation = { alignmentPeriod = "3600s", perSeriesAligner = "ALIGN_PERCENTILE_50" } } } }] } } },
        { xPos = 4, yPos = 8, width = 4, height = 4, widget = {
          title = "Catalog age"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"${local.log_metric}/${google_logging_metric.catalog_age.name}\""
            aggregation = { alignmentPeriod = "86400s", perSeriesAligner = "ALIGN_PERCENTILE_99" } } } }] } } },
        { xPos = 8, yPos = 8, width = 4, height = 4, widget = {
          title = "Outbox age"
          xyChart = { dataSets = [{ timeSeriesQuery = { timeSeriesFilter = {
            filter      = "metric.type=\"workload.googleapis.com/comply.outbox.oldest_unpublished_age\""
            aggregation = { alignmentPeriod = "60s", perSeriesAligner = "ALIGN_MAX" } } } }] } } }
      ]
    }
  })
}
