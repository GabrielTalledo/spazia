# Copia de los respaldos fuera de la cuenta (DAT-01, DLT-008). Solo existe con backup_offsite; sin destino
# no se crea nada y la copia queda [NO VERIFICADO] sin bloquear. El destino lo prepara el tesista en la
# otra cuenta (versionado y política que acepte al rol de réplica); aquí solo se declara el origen.

locals {
  offsite_enabled = var.backup_offsite != null
}

data "aws_iam_policy_document" "replication_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["s3.amazonaws.com"]
    }
    # Suplente confundido (SR-11): solo S3 de esta cuenta y desde el depósito de respaldos.
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
    condition {
      test     = "ArnLike"
      variable = "aws:SourceArn"
      values   = [aws_s3_bucket.this["backups"].arn]
    }
  }
}

resource "aws_iam_role" "backups_replication" {
  count = local.offsite_enabled ? 1 : 0

  name                 = "${local.name_prefix}-backups-replication"
  permissions_boundary = local.boundary_arn
  assume_role_policy   = data.aws_iam_policy_document.replication_assume.json
}

data "aws_iam_policy_document" "backups_replication" {
  count = local.offsite_enabled ? 1 : 0

  statement {
    sid       = "ReadSourceConfiguration"
    actions   = ["s3:GetReplicationConfiguration", "s3:ListBucket"]
    resources = [aws_s3_bucket.this["backups"].arn]
  }

  statement {
    sid       = "ReadSourceVersions"
    actions   = ["s3:GetObjectVersionForReplication", "s3:GetObjectVersionAcl", "s3:GetObjectVersionTagging"]
    resources = ["${aws_s3_bucket.this["backups"].arn}/*"]
  }

  statement {
    sid       = "WriteDestination"
    actions   = ["s3:ReplicateObject", "s3:ReplicateTags"]
    resources = ["${var.backup_offsite.bucket_arn}/*"]
  }
}

resource "aws_iam_role_policy" "backups_replication" {
  count = local.offsite_enabled ? 1 : 0

  name   = "${local.name_prefix}-backups-replication-policy"
  role   = aws_iam_role.backups_replication[0].id
  policy = data.aws_iam_policy_document.backups_replication[0].json
}

# Los borrados no se replican: la copia externa es el último recurso ante un borrado en la cuenta (D-04 (e)).
resource "aws_s3_bucket_replication_configuration" "backups" {
  count = local.offsite_enabled ? 1 : 0

  bucket = aws_s3_bucket.this["backups"].id
  role   = aws_iam_role.backups_replication[0].arn

  rule {
    id     = "offsite-copy"
    status = "Enabled"

    filter {}

    delete_marker_replication {
      status = "Disabled"
    }

    destination {
      bucket        = var.backup_offsite.bucket_arn
      account       = var.backup_offsite.account_id
      storage_class = "STANDARD_IA"
    }
  }

  depends_on = [aws_s3_bucket_versioning.this]
}
