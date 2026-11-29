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

  # Todo rol debe llevar el límite de permisos de bootstrap o la cuenta lo rechaza.
  boundary_arn = "arn:${data.aws_partition.current.partition}:iam::${data.aws_caller_identity.current.account_id}:policy/${local.project}-boundary"

  names = {
    ingest_queue     = "${local.name_prefix}-ingest"
    ingest_dlq       = "${local.name_prefix}-ingest-dlq"
    artifacts_bucket = "${local.name_prefix}-artifacts"
    backups_bucket   = "${local.name_prefix}-backups"
    photos_bucket    = "${local.name_prefix}-photos"
    reports_bucket   = "${local.name_prefix}-reports"
    web_bucket       = "${local.name_prefix}-web"
    core_repository  = "${local.name_prefix}-core"
    iot_rule         = replace("${local.name_prefix}-ingest", "-", "_")
    iot_presence     = replace("${local.name_prefix}-presence", "-", "_")
    iot_thing_type   = "${local.name_prefix}-node"
    iot_policy       = "${local.name_prefix}-node"
    iot_rules_role   = "${local.name_prefix}-iot-rules"
    probe_function   = "${local.name_prefix}-probe"
  }

  # Parámetros de Parameter Store (SPEC-007 R7). Los secretos de SPEC-003 §2.11 no
  # son recursos de la IaC: solo se declaran sus nombres, para que su valor nunca
  # entre al estado.
  parameters = {
    origin_verify  = "${local.parameter_path}/edge/origin-verify"
    image_current  = "${local.parameter_path}/core/image/current"
    image_previous = "${local.parameter_path}/core/image/previous"
    # Contraseñas de los roles de la base, generadas aquí con valor de solo escritura (R36).
    db_owner_password = "${local.parameter_path}/db/owner-password"
    db_app_password   = "${local.parameter_path}/db/app-password"
  }

  externally_loaded_parameter_names = [
    "${local.parameter_path}/assistant/provider",
    "${local.parameter_path}/identity/seed-admin-email",
    # Clave del proveedor de correo (AA-06, ADR-0016); la carga el tesista, nunca la IaC.
    "${local.parameter_path}/notification/email-api-key",
  ]

  # Tópicos del contrato AsyncAPI (SPEC-006); el segmento del nodo es el nombre de
  # la cosa conectada (INV-06). La validación entra por la ingesta en partes (ADR-0024 P3).
  thing_name_var = "$${iot:Connection.Thing.ThingName}"
  topic_prefix   = "${local.project}/${var.environment}/v1"
  ingest_kinds   = ["readings", "occupancy", "heartbeat", "event", "ack", "validation", "csr"]

  queue_retention_seconds = var.queue_retention_days * 86400
}
