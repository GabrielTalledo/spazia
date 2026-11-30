# Volcado lógico diario y semanal de la base (DLT-008, SD-09, D-04 (e)). Mecanismo: documento de órdenes de
# SSM con un script (ssm/db-backup.sh) y una asociación programada sobre la instancia del núcleo; así el
# volcado no engorda los datos de usuario (tope de 16 KiB) y no hay una segunda pieza de cómputo. El
# depósito versionado, cifrado y con retención vive en persistent (storage.tf). Solo existe con el núcleo
# encendido: con el entorno apagado la base no corre y la instantánea final la cubre (INV-13).

resource "aws_ssm_document" "db_backup" {
  count = local.core_on && var.backup_enabled ? 1 : 0

  name            = "${local.name_prefix}-db-backup"
  document_type   = "Command"
  document_format = "YAML"

  content = yamlencode({
    schemaVersion = "2.2"
    description   = "Copia de respaldo de la base de datos en el depósito ${local.persistent.buckets.backups}."
    parameters = {
      bucket = {
        type           = "String"
        description    = "Depósito de respaldos"
        default        = local.persistent.buckets.backups
        allowedPattern = "^tesis-spazia-[a-z0-9-]+$"
      }
      pgImage = {
        type           = "String"
        description    = "Imagen con el cliente de PostgreSQL de la versión del servidor"
        default        = var.backup_pg_image
        allowedPattern = "^[a-z0-9./_-]+:[A-Za-z0-9._-]+$"
      }
    }
    mainSteps = [{
      action = "aws:runShellScript"
      name   = "dumpDatabase"
      inputs = {
        timeoutSeconds = "1800"
        runCommand     = split("\n", trimspace(file("${path.module}/ssm/db-backup.sh")))
      }
    }]
  })

  tags = { Name = "${local.name_prefix}-db-backup" }
}

resource "aws_ssm_association" "db_backup" {
  count = local.core_on && var.backup_enabled ? 1 : 0

  name                        = aws_ssm_document.db_backup[0].name
  association_name            = "${local.name_prefix}-db-backup"
  schedule_expression         = var.backup_schedule
  apply_only_at_cron_interval = true
  max_concurrency             = "1"
  max_errors                  = "1"
  compliance_severity         = "HIGH"

  targets {
    key    = "tag:Name"
    values = [local.names.core_asg]
  }
}

# Un volcado fallido avisa al tema de persistent; sin dato no hay alarma (la instancia puede estar apagada).
resource "aws_cloudwatch_metric_alarm" "backup_failure" {
  count = local.core_on && var.backup_enabled ? 1 : 0

  alarm_name          = "${local.name_prefix}-backup-failure"
  alarm_description   = "Falló la copia de respaldo de la base de datos. Revisa la salida de la orden en Systems Manager y vuelve a ejecutarla."
  namespace           = "Spazia/Core"
  metric_name         = "BackupFailure"
  statistic           = "Sum"
  period              = 3600
  evaluation_periods  = 1
  threshold           = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = [local.persistent.alerts_topic_arn]
}

# Si el respaldo no corre no hay dato: sin BackupSuccess en 26 h la alarma salta (SR-10). Solo existe con el núcleo
# encendido; el volcado es diario, así que 26 horas seguidas sin éxito indican que la asociación no se ejecuta.
resource "aws_cloudwatch_metric_alarm" "backup_missing" {
  count = local.core_on && var.backup_enabled ? 1 : 0

  alarm_name          = "${local.name_prefix}-backup-missing"
  alarm_description   = "No hubo ninguna copia de respaldo correcta en 26 horas. Revisa si la tarea programada se ejecutó y su salida en Systems Manager."
  namespace           = "Spazia/Core"
  metric_name         = "BackupSuccess"
  statistic           = "Sum"
  period              = 3600
  evaluation_periods  = 26
  datapoints_to_alarm = 26
  threshold           = 1
  comparison_operator = "LessThanThreshold"
  treat_missing_data  = "breaching"
  alarm_actions       = [local.persistent.alerts_topic_arn]
}
