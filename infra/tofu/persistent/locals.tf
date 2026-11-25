locals {
  project     = "tesis-spazia"
  name_prefix = "${local.project}-${var.environment}"

  common_tags = {
    project = local.project
    env     = var.environment
  }

  # Recursos con datos: colas, depósitos, parámetros y registro (06 §10).
  protected_tags = merge(local.common_tags, { "spazia:protected" = "true" })

  parameter_path = "/${local.project}/${var.environment}"

  names = {
    ingest_queue     = "${local.name_prefix}-ingest"
    ingest_dlq       = "${local.name_prefix}-ingest-dlq"
    artifacts_bucket = "${local.name_prefix}-artifacts"
    backups_bucket   = "${local.name_prefix}-backups"
    photos_bucket    = "${local.name_prefix}-photos"
    core_repository  = "${local.name_prefix}-core"
    iot_rule         = replace("${local.name_prefix}-ingest", "-", "_")
    iot_thing_type   = "${local.name_prefix}-node"
    probe_function   = "${local.name_prefix}-probe"
  }

  queue_retention_seconds = var.queue_retention_days * 86400
}
