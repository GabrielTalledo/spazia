# Alarmas de DLT-020 que dependen de recursos persistentes y aviso de ventana larga
# (SPEC-007 R11 y R27). Todas avisan al tema de avisos, que llega al correo del tesista.

variable "alarm_iot_publish_in_max" {
  description = "Publicaciones IoT aceptadas por minuto sobre las que alarma el tráfico entrante (DLT-020); sin valor por defecto: se mide en PV-03. Null omite la alarma."
  type        = number
  default     = null
  nullable    = true
}

variable "probe_silence_intervals" {
  description = "Intervalos consecutivos sin latido que cuentan como silencio de la sonda [SUPUESTO: se mide en la primera ventana]."
  type        = number
  default     = 3
}

locals {
  alert_emails_count = nonsensitive(length(var.budget_notification_emails))
  alarm_actions      = [aws_sns_topic.alerts.arn]
}

resource "aws_sns_topic" "alerts" {
  name = "${local.name_prefix}-alerts"
}

# Los correos son datos personales: se reutilizan los del presupuesto y no se imprimen.
resource "aws_sns_topic_subscription" "alerts_email" {
  count = local.alert_emails_count

  topic_arn = aws_sns_topic.alerts.arn
  protocol  = "email"
  endpoint  = var.budget_notification_emails[count.index]
}

data "aws_iam_policy_document" "alerts" {
  statement {
    sid       = "AllowCloudWatchAlarms"
    actions   = ["sns:Publish"]
    resources = [aws_sns_topic.alerts.arn]
    principals {
      type        = "Service"
      identifiers = ["cloudwatch.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "aws:SourceAccount"
      values   = [data.aws_caller_identity.current.account_id]
    }
  }
}

data "aws_iam_policy_document" "alerts_with_events" {
  source_policy_documents = [data.aws_iam_policy_document.alerts.json]

  statement {
    sid       = "AllowEventBridgeIotAudit"
    actions   = ["sns:Publish"]
    resources = [aws_sns_topic.alerts.arn]
    principals {
      type        = "Service"
      identifiers = ["events.amazonaws.com"]
    }
    condition {
      test     = "ArnEquals"
      variable = "aws:SourceArn"
      values   = [aws_cloudwatch_event_rule.iot_certificate_update.arn]
    }
  }
}

resource "aws_sns_topic_policy" "alerts" {
  arn    = aws_sns_topic.alerts.arn
  policy = data.aws_iam_policy_document.alerts_with_events.json
}

resource "aws_cloudwatch_metric_alarm" "queue_oldest_age" {
  alarm_name          = "${local.name_prefix}-ingest-oldest-age"
  alarm_description   = "Los datos de los nodos tardan en guardarse: un mensaje espera en la cola de entrada más de lo permitido. Revisa que la plataforma esté encendida y sana, y sus registros de recepción."
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateAgeOfOldestMessage"
  dimensions          = { QueueName = local.names.ingest_queue }
  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = 1
  threshold           = var.alarm_queue_oldest_age_seconds
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}

resource "aws_cloudwatch_metric_alarm" "dlq_not_empty" {
  alarm_name          = "${local.name_prefix}-ingest-dlq-not-empty"
  alarm_description   = "Hay mensajes que no se pudieron procesar y quedaron en la cola de fallidos. Revisa su contenido y los registros de la plataforma antes de reenviarlos."
  namespace           = "AWS/SQS"
  metric_name         = "ApproximateNumberOfMessagesVisible"
  dimensions          = { QueueName = local.names.ingest_dlq }
  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = 1
  threshold           = var.alarm_dlq_messages_min
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}

# IoT Core no publica una métrica de bytes: el tráfico entrante se vigila con las
# publicaciones aceptadas por minuto.
resource "aws_cloudwatch_metric_alarm" "iot_inbound" {
  count = var.alarm_iot_publish_in_max == null ? 0 : 1

  alarm_name          = "${local.name_prefix}-iot-inbound"
  alarm_description   = "Los nodos envían más mensajes de lo normal desde hace 5 minutos. Revisa en la consola de dispositivos qué nodo envía de más y ponlo en cuarentena si corresponde."
  namespace           = "AWS/IoT"
  metric_name         = "PublishIn.Success"
  statistic           = "Sum"
  period              = 60
  evaluation_periods  = 5
  threshold           = var.alarm_iot_publish_in_max
  comparison_operator = "GreaterThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}

# Datos ausentes cuentan como falla: sin latido, la sonda no corre (INV-16).
resource "aws_cloudwatch_metric_alarm" "probe_silence" {
  alarm_name          = "${local.name_prefix}-probe-silence"
  alarm_description   = "La comprobación externa dejó de informar. Revisa la función programada, su calendario y sus registros."
  namespace           = "Spazia/Probe"
  metric_name         = "Heartbeat"
  statistic           = "Sum"
  period              = var.probe_interval_minutes * 60
  evaluation_periods  = var.probe_silence_intervals
  threshold           = 1
  comparison_operator = "LessThanThreshold"
  treat_missing_data  = "breaching"
  alarm_actions       = local.alarm_actions
}

# R27: el entorno lleva encendido todas las horas de la ventana permitida.
resource "aws_cloudwatch_metric_alarm" "window_too_long" {
  alarm_name          = "${local.name_prefix}-window-too-long"
  alarm_description   = "La plataforma lleva encendida más horas seguidas de las permitidas. Apágala para no generar costo."
  namespace           = "Spazia/Probe"
  metric_name         = "EnvironmentOn"
  statistic           = "Minimum"
  period              = 3600
  evaluation_periods  = var.max_window_hours
  threshold           = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}

# Falla persistente de la salud por la CDN con el entorno encendido (R9).
# probe_enabled solo gobierna esta alarma; la sonda siempre existe (H4).
resource "aws_cloudwatch_metric_alarm" "probe_unhealthy" {
  count = var.probe_enabled ? 1 : 0

  alarm_name          = "${local.name_prefix}-probe-unhealthy"
  alarm_description   = "La comprobación externa ve fallas con la plataforma encendida. Revisa la salud de la instancia, la base de datos y la distribución web."
  namespace           = "Spazia/Probe"
  metric_name         = "Success"
  statistic           = "Minimum"
  period              = var.probe_interval_minutes * 60
  evaluation_periods  = 3
  threshold           = 1
  comparison_operator = "LessThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions
}
