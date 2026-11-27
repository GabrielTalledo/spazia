# Pruebas de la sonda, el tema de avisos y las alarmas (SPEC-007 R8 a R11 y R27,
# H4) con proveedores simulados: no llaman a AWS.

mock_provider "aws" {
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_partition" {
    defaults = { partition = "aws" }
  }
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111111111111:role/mock" }
  }
  mock_resource "aws_sns_topic" {
    defaults = { arn = "arn:aws:sns:us-east-1:111111111111:mock" }
  }
  mock_resource "aws_lambda_function" {
    defaults = { arn = "arn:aws:lambda:us-east-1:111111111111:function:mock" }
  }
  mock_resource "aws_cloudwatch_event_rule" {
    defaults = { arn = "arn:aws:events:us-east-1:111111111111:rule/mock" }
  }
  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:us-east-1:111111111111:log-group:mock" }
  }
  mock_resource "aws_ssm_parameter" {
    defaults = { arn = "arn:aws:ssm:us-east-1:111111111111:parameter/mock" }
  }
}

mock_provider "archive" {}

mock_provider "random" {}

variables {
  adopt_account_budget       = false
  environment                = "prod"
  budget_notification_emails = ["avisos@example.com"]
}

run "sonda_existe_siempre_y_corre_cada_minuto" {
  command = plan

  assert {
    condition     = aws_lambda_function.probe.function_name == "tesis-spazia-prod-probe"
    error_message = "La sonda siempre existe, con prefijo tesis-spazia (H4)."
  }

  assert {
    condition     = aws_cloudwatch_event_rule.probe.schedule_expression == "rate(1 minute)"
    error_message = "La sonda debe correr cada probe_interval_minutes (R8, D-19)."
  }

  assert {
    condition     = aws_lambda_function.probe.environment[0].variables["STATE_PARAMETER"] == "/tesis-spazia/prod/environment/state"
    error_message = "La sonda lee el estado del entorno de R24."
  }
}

run "intervalo_se_respeta" {
  command = plan

  variables {
    probe_interval_minutes = 5
  }

  assert {
    condition     = aws_cloudwatch_event_rule.probe.schedule_expression == "rate(5 minutes)"
    error_message = "El intervalo de la sonda sale de la variable."
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.probe_silence.period == 300
    error_message = "El silencio se mide en intervalos de la sonda."
  }
}

run "rol_de_la_sonda_sin_comodines_salvo_lista_cerrada" {
  command = plan

  assert {
    condition = alltrue([
      for s in data.aws_iam_policy_document.probe.statement :
      contains(["DescribeGroups", "PublishMetrics"], s.sid) || !contains(s.resources, "*")
    ])
    error_message = "Solo DescribeAutoScalingGroups y PutMetricData admiten recurso comodín (H3)."
  }

  assert {
    condition = alltrue([
      for s in data.aws_iam_policy_document.probe.statement :
      s.sid != "PublishMetrics" || (length(s.condition) == 1 && one(s.condition).variable == "cloudwatch:namespace")
    ])
    error_message = "PutMetricData debe acotarse por espacio de nombres."
  }
}

run "alarmas_de_r11" {
  command = plan

  assert {
    condition     = aws_cloudwatch_metric_alarm.queue_oldest_age.threshold == 300 && aws_cloudwatch_metric_alarm.queue_oldest_age.dimensions["QueueName"] == "tesis-spazia-prod-ingest"
    error_message = "Edad del mensaje más antiguo: 300 s sobre la cola de ingreso (DLT-020)."
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.dlq_not_empty.threshold == 1 && aws_cloudwatch_metric_alarm.dlq_not_empty.dimensions["QueueName"] == "tesis-spazia-prod-ingest-dlq"
    error_message = "La DLQ alarma con al menos 1 mensaje."
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.probe_silence.treat_missing_data == "breaching"
    error_message = "Los datos ausentes de la sonda cuentan como falla (R11)."
  }

  assert {
    condition     = length(aws_cloudwatch_metric_alarm.iot_inbound) == 0
    error_message = "Sin umbral medido no se crea la alarma de tráfico IoT."
  }
}

run "alarma_iot_con_umbral" {
  command = plan

  variables {
    alarm_iot_publish_in_max = 600
  }

  assert {
    condition     = length(aws_cloudwatch_metric_alarm.iot_inbound) == 1
    error_message = "Con umbral dado se crea la alarma de tráfico IoT."
  }
}

run "aviso_de_ventana_larga_r27" {
  command = plan

  assert {
    condition     = aws_cloudwatch_metric_alarm.window_too_long.evaluation_periods == 12 && aws_cloudwatch_metric_alarm.window_too_long.period == 3600
    error_message = "R27: 12 horas por defecto."
  }

  assert {
    condition     = contains(aws_cloudwatch_metric_alarm.window_too_long.alarm_actions, aws_sns_topic.alerts.arn)
    error_message = "El aviso de ventana larga llega al tema de avisos."
  }
}

run "ventana_configurable" {
  command = plan

  variables {
    max_window_hours = 6
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.window_too_long.evaluation_periods == 6
    error_message = "max_window_hours fija las horas de la alarma."
  }
}

run "dlt020_umbrales_de_la_cola_y_de_la_sonda_son_variables" {
  command = plan

  variables {
    alarm_dlq_messages_min         = 3
    alarm_queue_oldest_age_seconds = 120
    probe_silence_intervals        = 5
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.dlq_not_empty.threshold == 3 && aws_cloudwatch_metric_alarm.queue_oldest_age.threshold == 120
    error_message = "Los umbrales de la cola de fallidos y de la antigüedad salen de variables (DLT-020)."
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.probe_silence.evaluation_periods == 5 && aws_cloudwatch_metric_alarm.probe_silence.treat_missing_data == "breaching"
    error_message = "El silencio de la sonda cuenta los intervalos de la variable y trata el dato ausente como falla (INV-16)."
  }
}

run "dat01_copia_fuera_de_la_cuenta_con_destino" {
  command = plan

  variables {
    backup_offsite = {
      bucket_arn = "arn:aws:s3:::destino-respaldos-externo"
      account_id = "222222222222"
    }
  }

  assert {
    condition = (
      length(aws_s3_bucket_replication_configuration.backups) == 1
      && one(aws_s3_bucket_replication_configuration.backups[0].rule).id == "offsite-copy"
      && one(one(aws_s3_bucket_replication_configuration.backups[0].rule).destination).account == "222222222222"
      && one(one(aws_s3_bucket_replication_configuration.backups[0].rule).delete_marker_replication).status == "Disabled"
    )
    error_message = "Con destino, el depósito de respaldos se replica a la otra cuenta y no replica borrados."
  }

  assert {
    condition     = startswith(aws_iam_role.backups_replication[0].name, "tesis-spazia-") && endswith(aws_iam_role.backups_replication[0].permissions_boundary, ":policy/tesis-spazia-boundary")
    error_message = "El rol de réplica lleva el prefijo del proyecto y el límite de permisos."
  }

  assert {
    condition     = alltrue([for s in data.aws_iam_policy_document.backups_replication[0].statement : !contains(s.resources, "*") && !anytrue([for a in s.actions : endswith(a, ":*")])])
    error_message = "El rol de réplica no admite comodines de acción ni de recurso."
  }
}

run "dat01_destino_invalido_falla" {
  command = plan

  variables {
    backup_offsite = {
      bucket_arn = "no-es-un-arn"
      account_id = "222222222222"
    }
  }

  expect_failures = [var.backup_offsite]
}

run "avisos_llegan_al_correo" {
  command = plan

  assert {
    condition     = length(aws_sns_topic_subscription.alerts_email) == 1
    error_message = "Cada correo de avisos tiene su suscripción."
  }
}
