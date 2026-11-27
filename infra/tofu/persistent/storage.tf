# Depósitos de prod (SPEC-007 R5; DLT-008, SD-12, RS-12): web, artefactos, respaldos,
# fotos y reportes (ADR-0015). Todos cifrados, con bloqueo de acceso público, política que exige TLS,
# spazia:protected y prevent_destroy.

locals {
  buckets = {
    web       = { name = local.names.web_bucket, versioned = false }
    artifacts = { name = local.names.artifacts_bucket, versioned = true }
    backups   = { name = local.names.backups_bucket, versioned = true }
    photos    = { name = local.names.photos_bucket, versioned = true }
    reports   = { name = local.names.reports_bucket, versioned = false }
  }

  # TLS obligatorio en todos; la web, además, la lee la CDN por control de acceso de
  # origen. La distribución vive en environment, así que la condición acota a las
  # distribuciones de la propia cuenta en vez de a un ARN concreto.
  bucket_policies = {
    for key, b in local.buckets : key => {
      Version = "2012-10-17"
      Statement = concat(
        [{
          Sid       = "DenyInsecureTransport"
          Effect    = "Deny"
          Principal = "*"
          Action    = "s3:*"
          Resource  = [aws_s3_bucket.this[key].arn, "${aws_s3_bucket.this[key].arn}/*"]
          Condition = { Bool = { "aws:SecureTransport" = "false" } }
        }],
        key == "web" ? [{
          Sid       = "AllowCdnRead"
          Effect    = "Allow"
          Principal = { Service = "cloudfront.amazonaws.com" }
          Action    = "s3:GetObject"
          Resource  = "${aws_s3_bucket.this[key].arn}/*"
          Condition = {
            ArnLike = { "AWS:SourceArn" = "arn:${data.aws_partition.current.partition}:cloudfront::${data.aws_caller_identity.current.account_id}:distribution/*" }
          }
        }] : [],
      )
    }
  }
}

resource "aws_s3_bucket" "this" {
  for_each = local.buckets

  bucket = each.value.name
  tags   = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_s3_bucket_public_access_block" "this" {
  for_each = local.buckets

  bucket                  = aws_s3_bucket.this[each.key].id
  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "this" {
  for_each = local.buckets

  bucket = aws_s3_bucket.this[each.key].id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "this" {
  for_each = local.buckets

  bucket = aws_s3_bucket.this[each.key].id

  rule {
    bucket_key_enabled = true

    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_versioning" "this" {
  for_each = local.buckets

  bucket = aws_s3_bucket.this[each.key].id

  versioning_configuration {
    status = each.value.versioned ? "Enabled" : "Disabled"
  }
}

# Respaldos (DLT-008, D-04 (e)): los volcados diarios se conservan daily_dumps_kept_days días y los
# semanales weekly_dumps_kept semanas; las versiones no vigentes, una semana más.
resource "aws_s3_bucket_lifecycle_configuration" "backups" {
  bucket = aws_s3_bucket.this["backups"].id

  rule {
    id     = "daily-dumps-retention"
    status = "Enabled"

    filter {
      prefix = "daily/"
    }

    expiration {
      days = var.daily_dumps_kept_days
    }

    noncurrent_version_expiration {
      noncurrent_days = 7
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = 7
    }
  }

  # Marca del último volcado fallido (status/last-failure.json, FE-97): solo se conserva la vigente.
  rule {
    id     = "status-markers"
    status = "Enabled"

    filter {
      prefix = "status/"
    }

    noncurrent_version_expiration {
      noncurrent_days = 1
    }
  }

  rule {
    id     = "weekly-dumps-retention"
    status = "Enabled"

    filter {
      prefix = "weekly/"
    }

    expiration {
      days = var.weekly_dumps_kept * 7
    }

    noncurrent_version_expiration {
      noncurrent_days = 7
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = 7
    }
  }

  depends_on = [aws_s3_bucket_versioning.this]
}

# Reportes generados: el archivo vive lo mismo que su fila `report` (2 años, data-model §5); la descarga
# firmada dura minutos (ADR-0015). Pasado el plazo se borra solo para no acumular datos fuera de la retención.
resource "aws_s3_bucket_lifecycle_configuration" "reports" {
  bucket = aws_s3_bucket.this["reports"].id

  rule {
    id     = "reports-expiry"
    status = "Enabled"

    filter {
      prefix = "reports/"
    }

    expiration {
      days = 730
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }
  }
}

# Las fotos llevan su propia política (photos.tf): además de TLS admite la lectura de la CDN
# solo sobre media/* (ADR-0013).
resource "aws_s3_bucket_policy" "this" {
  for_each = { for k, b in local.buckets : k => b if k != "photos" }

  bucket = aws_s3_bucket.this[each.key].id
  policy = jsonencode(local.bucket_policies[each.key])

  depends_on = [aws_s3_bucket_public_access_block.this]
}
