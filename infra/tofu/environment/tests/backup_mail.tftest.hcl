# Pruebas de F3-07: volcado lógico (DLT-008), correo de las notificaciones (AA-06), sesiones de prueba (ADR-0011)
# y la aserción de DLT-043, con proveedor simulado: no llaman a AWS.

mock_provider "aws" {
  mock_resource "aws_cloudfront_function" {
    defaults = { arn = "arn:aws:cloudfront::111111111111:function/mock" }
  }
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_partition" {
    defaults = { partition = "aws" }
  }
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_data "aws_ssm_parameter" {
    defaults = { value = "{\"current\":\"valor-vigente-simulado\",\"next\":\"valor-siguiente-simulado\"}" }
  }
}

mock_provider "aws" {
  alias = "us_east_1"
}

variables {
  environment = "prod"
  power_on    = true
}

run "dlt008_volcado_programado_sobre_el_nucleo" {
  command = plan

  assert {
    condition = (
      length(aws_ssm_association.db_backup) == 1
      && aws_ssm_association.db_backup[0].schedule_expression == "cron(0 8 * * ? *)"
      && aws_ssm_association.db_backup[0].apply_only_at_cron_interval == true
      && one(aws_ssm_association.db_backup[0].targets).key == "tag:Name"
      && aws_ssm_association.db_backup[0].association_name == "tesis-spazia-prod-db-backup"
    )
    error_message = "El volcado corre a la hora programada sobre la instancia del núcleo y no al crear la asociación."
  }

  assert {
    condition = (
      strcontains(join(" ", yamldecode(aws_ssm_document.db_backup[0].content).mainSteps[0].inputs.runCommand), "pg_dump --format=custom")
      && strcontains(join(" ", yamldecode(aws_ssm_document.db_backup[0].content).mainSteps[0].inputs.runCommand), "--sse AES256")
      && strcontains(join(" ", yamldecode(aws_ssm_document.db_backup[0].content).mainSteps[0].inputs.runCommand), "weekly/spazia-")
      && yamldecode(aws_ssm_document.db_backup[0].content).parameters.bucket.default == "tesis-spazia-prod-backups"
    )
    error_message = "El script vuelca con pg_dump, sube cifrado al depósito de respaldos y deja la copia semanal."
  }

  assert {
    condition     = !can(regex("(?i)(PGPASSWORD|--password)", aws_ssm_document.db_backup[0].content))
    error_message = "El volcado no pasa contraseñas por la línea de órdenes."
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.backup_failure[0].namespace == "Spazia/Core" && aws_cloudwatch_metric_alarm.backup_failure[0].treat_missing_data == "notBreaching"
    error_message = "Un volcado fallido alarma y la ausencia de dato no."
  }

  assert {
    condition     = strcontains(join(" ", yamldecode(aws_ssm_document.db_backup[0].content).mainSteps[0].inputs.runCommand), "status/last-failure.json")
    error_message = "Un volcado fallido deja su marca para la vista del respaldo (FE-97)."
  }

  assert {
    condition = (
      strcontains(local.user_data, "SPAZIA_BACKUP_%s\\n' BUCKET=tesis-spazia-prod-backups")
      && strcontains(local.user_data, "OFFSITEENABLED=false")
    )
    error_message = "core.env lleva el depósito de respaldos y si hay copia externa (FE-97, DAT-01)."
  }
}

run "dlt008_sin_volcado_si_se_desactiva" {
  command = plan

  variables {
    backup_enabled = false
  }

  assert {
    condition     = length(aws_ssm_association.db_backup) == 0 && length(aws_ssm_document.db_backup) == 0
    error_message = "Con backup_enabled = false no hay documento ni asociación."
  }
}

run "dlt008_apagado_no_hay_volcado" {
  command = plan

  variables {
    power_on = false
  }

  assert {
    condition     = length(aws_ssm_association.db_backup) == 0
    error_message = "Con el entorno apagado la base no corre: la instantánea final cubre (INV-13)."
  }
}

run "aa06_correo_real_va_a_core_env_sin_clave" {
  command = plan

  variables {
    mail_provider = "resend"
    mail_from     = "Spazia <avisos@example.com>"
  }

  assert {
    condition = (
      strcontains(local.user_data, "SPAZIA_MAIL_PROVIDER=resend")
      && strcontains(local.user_data, "SPAZIA_MAIL_DAILY_BUDGET=80")
      && strcontains(local.user_data, "SPAZIA_MAIL_API_KEY_PARAMETER=$PARAMETER_PATH/notification/email-api-key")
    )
    error_message = "Con Resend, core.env lleva proveedor, tope de 80 al día y el NOMBRE del parámetro de la clave."
  }

  assert {
    condition = (
      strcontains(local.user_data, "SPAZIA_MAIL_UNSUBSCRIBE_PARAMETER_PREFIX=$PARAMETER_PATH/email/unsubscribe-hmac")
      && strcontains(local.user_data, "SPAZIA_MAIL_UNSUBSCRIBE_ACTIVE_KID=k1")
    )
    error_message = "Con Resend, core.env lleva el prefijo SSM y el kid activo de la baja (ADR-0020), no la clave."
  }

  assert {
    condition     = !can(regex("re_[A-Za-z0-9]{16,}", local.user_data)) && !can(regex("notification/email-api-key[[:space:]]*--with-decryption", local.user_data))
    error_message = "La plantilla no lleva ni lee la clave del proveedor: solo la ubicación (SD-12)."
  }

  assert {
    condition     = length(local.user_data) <= 16384 && length(base64gzip(local.user_data)) <= 12000
    error_message = "Los datos de usuario siguen dentro del tope de EC2."
  }
}

run "aa06_sin_proveedor_no_hay_variables_de_correo" {
  command = plan

  assert {
    condition     = !strcontains(local.user_data, "SPAZIA_MAIL_")
    error_message = "Con mail_provider = none rige el doble en memoria y core.env no lleva SPAZIA_MAIL_*."
  }
}

run "aa06_proveedor_sin_remitente_se_avisa" {
  command = plan

  variables {
    mail_provider = "resend"
  }

  expect_failures = [check.mail_requires_sender]
}

run "adr0011_sesiones_de_prueba_300_s_y_solo_admin" {
  command = plan

  assert {
    condition = (
      yamldecode(aws_ssm_document.issue_test_sessions[0].content).mainSteps[0].inputs.timeoutSeconds == "300"
      && strcontains(aws_ssm_document.issue_test_sessions[0].content, "adminOnly")
      && strcontains(aws_ssm_document.issue_test_sessions[0].content, "ROLES=admin")
    )
    error_message = "La orden de sesiones de prueba espera 300 s y admite la opción solo-admin."
  }
}

run "dlt043_ignore_changes_de_la_version_minima_de_tls_intacto" {
  command = plan

  assert {
    condition     = strcontains(file("${path.module}/cdn.tf"), "ignore_changes = [viewer_certificate[0].minimum_protocol_version]")
    error_message = "DLT-043: el ignore_changes de minimum_protocol_version se conserva hasta AA-04."
  }

  assert {
    condition     = aws_cloudfront_distribution.web[0].viewer_certificate[0].minimum_protocol_version == "TLSv1.2_2021"
    error_message = "DLT-043: la IaC sigue declarando TLSv1.2_2021."
  }
}
