# Datos de la cuenta y referencias por nombre a lo que crea persistent (SPEC-007 R16, R20).
# Los ARN se arman con los nombres de local.names para que el plan no dependa del estado
# de persistent; solo la cabecera secreta se lee, porque la CDN necesita su valor.

data "aws_caller_identity" "current" {}

data "aws_partition" "current" {}

# Clave administrada de Parameter Store: descifra las claves del proveedor del asistente (iam.tf).
data "aws_kms_alias" "ssm" {
  name = "alias/aws/ssm"
}

data "aws_region" "current" {}

# Lista de prefijos administrada de la CDN para orígenes (D-13, INV-14).
data "aws_ec2_managed_prefix_list" "cdn_origin" {
  name = "com.amazonaws.global.cloudfront.origin-facing"
}

locals {
  account_id = data.aws_caller_identity.current.account_id
  partition  = data.aws_partition.current.partition
  # Dos zonas fijas (D-13): a y b existen en us-east-1 para t4g y db.t4g.
  azs = [for i in range(var.az_count) : "${var.region}${substr("abcdef", i, 1)}"]

  # Lo que persistent crea, por nombre (SPEC-007 §2.1).
  persistent = {
    ingest_queue_arn = "arn:${local.partition}:sqs:${var.region}:${local.account_id}:${local.name_prefix}-ingest"
    ingest_dlq_arn   = "arn:${local.partition}:sqs:${var.region}:${local.account_id}:${local.name_prefix}-ingest-dlq"
    alerts_topic_arn = "arn:${local.partition}:sns:${var.region}:${local.account_id}:${local.name_prefix}-alerts"
    ingest_queue_url = "https://sqs.${var.region}.amazonaws.com/${local.account_id}/${local.name_prefix}-ingest"
    repository_name  = "${local.name_prefix}-core"
    repository_arn   = "arn:${local.partition}:ecr:${var.region}:${local.account_id}:repository/${local.name_prefix}-core"
    repository_url   = "${local.account_id}.dkr.ecr.${var.region}.amazonaws.com/${local.name_prefix}-core"
    web_bucket       = "${local.name_prefix}-web"
    reports_bucket   = "${local.name_prefix}-reports"
    parameter_path   = "/${local.project}/${var.environment}"
    buckets = {
      artifacts = "${local.name_prefix}-artifacts"
      backups   = "${local.name_prefix}-backups"
      photos    = "${local.name_prefix}-photos"
    }
  }

  parameter_arn_prefix = "arn:${local.partition}:ssm:${var.region}:${local.account_id}:parameter${local.persistent.parameter_path}"
  boundary_arn         = "arn:${local.partition}:iam::${local.account_id}:policy/${local.project}-boundary"
}

# Cabecera secreta del origen: dos valores (vigente y siguiente) generados en persistent.
# La CDN envía el vigente (R20); el valor nunca se imprime (sensible).
data "aws_ssm_parameter" "origin_verify" {
  count = local.core_on ? 1 : 0

  name            = "${local.persistent.parameter_path}/edge/origin-verify"
  with_decryption = true
}

locals {
  origin_verify_current = local.core_on ? try(jsondecode(data.aws_ssm_parameter.origin_verify[0].value).current, data.aws_ssm_parameter.origin_verify[0].value) : null
}
