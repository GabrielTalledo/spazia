# Depósito del estado remoto de los tres conjuntos (06 §10, D-20, SPEC-003 R36).
# Versiones, cifrado SSE-S3 sin KMS (sin costo extra), sin acceso público y TLS
# obligatorio; el bloqueo es nativo (use_lockfile) y no usa tabla de DynamoDB.

resource "aws_s3_bucket" "state" {
  bucket = local.state_bucket_name
  tags   = local.protected_tags

  # Perder el estado deja la infraestructura sin dueño: nunca se destruye por IaC.
  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_s3_bucket_versioning" "state" {
  bucket = aws_s3_bucket.state.id

  versioning_configuration {
    status = "Enabled"
  }
}

resource "aws_s3_bucket_server_side_encryption_configuration" "state" {
  bucket = aws_s3_bucket.state.id

  rule {
    apply_server_side_encryption_by_default {
      sse_algorithm = "AES256"
    }
  }
}

resource "aws_s3_bucket_public_access_block" "state" {
  bucket = aws_s3_bucket.state.id

  block_public_acls       = true
  block_public_policy     = true
  ignore_public_acls      = true
  restrict_public_buckets = true
}

resource "aws_s3_bucket_ownership_controls" "state" {
  bucket = aws_s3_bucket.state.id

  rule {
    object_ownership = "BucketOwnerEnforced"
  }
}

# El ARN se arma desde el nombre para que la política sea conocida en el plan.
locals {
  state_bucket_arn = "arn:aws:s3:::${local.state_bucket_name}"
}

resource "aws_s3_bucket_policy" "state" {
  bucket = aws_s3_bucket.state.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "DenyInsecureTransport"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource  = [local.state_bucket_arn, "${local.state_bucket_arn}/*"]
        Condition = { Bool = { "aws:SecureTransport" = "false" } }
      },
    ]
  })

  # El bloqueo de acceso público va primero para que la política nunca quede expuesta.
  depends_on = [aws_s3_bucket_public_access_block.state]
}
