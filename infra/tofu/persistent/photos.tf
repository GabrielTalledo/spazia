# Depósito privado de fotos (ADR-0013; D-22, INV-07, INV-13). Las subidas prefirmadas
# llegan a incoming/ y caducan; el núcleo escribe las variantes sin EXIF bajo media/ y borra
# el original. Solo media/* lo lee la CDN (control de acceso de origen) y solo con URL
# firmada (grupo de claves en environment). El original no debe sobrevivir como versión
# no vigente, porque lleva el EXIF del autor: de ahí la caducidad de versiones antiguas.

locals {
  cdn_distribution_arn_pattern = "arn:${data.aws_partition.current.partition}:cloudfront::${data.aws_caller_identity.current.account_id}:distribution/*"
}

resource "aws_s3_bucket_lifecycle_configuration" "photos" {
  bucket = aws_s3_bucket.this["photos"].id

  rule {
    id     = "incoming-expiry"
    status = "Enabled"

    filter {
      prefix = "incoming/"
    }

    expiration {
      days = var.photo_incoming_expire_days
    }

    noncurrent_version_expiration {
      noncurrent_days = 1
    }

    abort_incomplete_multipart_upload {
      days_after_initiation = 1
    }
  }

  rule {
    id     = "media-noncurrent-expiry"
    status = "Enabled"

    filter {
      prefix = "media/"
    }

    noncurrent_version_expiration {
      noncurrent_days = 7
    }
  }

  depends_on = [aws_s3_bucket_versioning.this]
}

# Subida directa desde el navegador con la URL PUT prefirmada: solo PUT y solo desde los
# orígenes declarados. Sin orígenes no hay CORS (la subida solo se ejercería desde el servidor).
resource "aws_s3_bucket_cors_configuration" "photos" {
  count = length(var.photo_upload_origins) > 0 ? 1 : 0

  bucket = aws_s3_bucket.this["photos"].id

  cors_rule {
    allowed_methods = ["PUT"]
    allowed_origins = var.photo_upload_origins
    allowed_headers = ["Content-Type", "Content-Length"]
    expose_headers  = ["ETag"]
    max_age_seconds = 3000
  }
}

resource "aws_s3_bucket_policy" "photos" {
  bucket = aws_s3_bucket.this["photos"].id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid       = "DenyInsecureTransport"
        Effect    = "Deny"
        Principal = "*"
        Action    = "s3:*"
        Resource  = [aws_s3_bucket.this["photos"].arn, "${aws_s3_bucket.this["photos"].arn}/*"]
        Condition = { Bool = { "aws:SecureTransport" = "false" } }
      },
      {
        Sid       = "AllowCdnReadMediaOnly"
        Effect    = "Allow"
        Principal = { Service = "cloudfront.amazonaws.com" }
        Action    = "s3:GetObject"
        Resource  = "${aws_s3_bucket.this["photos"].arn}/media/*"
        Condition = { ArnLike = { "AWS:SourceArn" = local.cdn_distribution_arn_pattern } }
      },
    ]
  })

  depends_on = [aws_s3_bucket_public_access_block.this]
}
