# Rol que IoT Jobs asume para firmar la URL de descarga del artefacto (SPEC-023, ADR-0021, D-13): el documento del
# trabajo lleva ${aws:iot:s3-presigned-url:...} y Jobs la resuelve con este rol, no con el del núcleo. Solo lectura de
# models/* (modelos y versiones del agente comparten el prefijo); la confianza se acota a la cuenta propia.

locals {
  jobs_presign_role_name = "${local.name_prefix}-jobs-presign"
  jobs_presign_role_arn  = "arn:${local.partition}:iam::${local.account_id}:role/${local.jobs_presign_role_name}"
}

data "aws_iam_policy_document" "jobs_presign_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["iot.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [local.account_id]
    }
  }
}

data "aws_iam_policy_document" "jobs_presign" {
  statement {
    sid       = "ReadModelArtifacts"
    actions   = ["s3:GetObject"]
    resources = ["arn:${local.partition}:s3:::${local.persistent.buckets.artifacts}/models/*"]
  }
}

resource "aws_iam_role" "jobs_presign" {
  count = local.core_on ? 1 : 0

  name                 = local.jobs_presign_role_name
  permissions_boundary = local.boundary_arn
  assume_role_policy   = data.aws_iam_policy_document.jobs_presign_assume.json
}

resource "aws_iam_role_policy" "jobs_presign" {
  count = local.core_on ? 1 : 0

  name   = "${local.jobs_presign_role_name}-policy"
  role   = aws_iam_role.jobs_presign[0].id
  policy = data.aws_iam_policy_document.jobs_presign.json
}
