# implements: GCP-06, FR-03
# Raw artifacts are evidence: private, create-only, kept forever (moved to Nearline after a year, never deleted).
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

variable "name" {
  type = string
}

variable "writer_email" {
  type        = string
  description = "The only principal that may create objects (the ingestion service account)"
}

resource "google_storage_bucket" "this" {
  project                     = var.project_id
  name                        = var.name
  location                    = var.region
  storage_class               = "STANDARD"
  uniform_bucket_level_access = true
  public_access_prevention    = "enforced"
  force_destroy               = false

  # Every write is create-only (ifGenerationMatch=0), so there is never an older generation to keep.
  versioning {
    enabled = false
  }

  # No rule deletes objects: deleting evidence is a reviewed human action.
  lifecycle_rule {
    condition {
      age = 365
    }
    action {
      type          = "SetStorageClass"
      storage_class = "NEARLINE"
    }
  }
}

# objectCreator creates objects and cannot overwrite or delete them.
resource "google_storage_bucket_iam_member" "writer" {
  bucket = google_storage_bucket.this.name
  role   = "roles/storage.objectCreator"
  member = "serviceAccount:${var.writer_email}"
}

# Normalization reads each stored artifact back. objectViewer only reads: no overwrite, no delete.
resource "google_storage_bucket_iam_member" "reader" {
  bucket = google_storage_bucket.this.name
  role   = "roles/storage.objectViewer"
  member = "serviceAccount:${var.writer_email}"
}

output "name" {
  value = google_storage_bucket.this.name
}
