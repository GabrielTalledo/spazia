# Conexión del núcleo a la base y bootstrap (SPEC-007 R34 a R40, ADR-0009) con proveedor simulado:
# no llaman a AWS. Los textos de la plantilla se comprueban sobre el archivo y sobre local.user_data.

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
  mock_resource "aws_db_instance" {
    defaults = {
      address = "tesis-spazia-prod-db.simulada.us-east-1.rds.amazonaws.com"
      port    = 5432
      master_user_secret = [{
        kms_key_id    = "alias/aws/secretsmanager"
        secret_arn    = "arn:aws:secretsmanager:us-east-1:111111111111:secret:rds!db-simulado-AbCdEf"
        secret_status = "active"
      }]
    }
  }
}

mock_provider "aws" {
  alias = "us_east_1"
}

variables {
  environment                  = "prod"
  alarm_cpu_credit_balance_min = 17
  power_on                     = true
}

run "r34_anfitrion_y_puerto_vienen_de_la_base" {
  command = plan

  assert {
    condition = (
      output.db_wiring.host == "tesis-spazia-prod-db.simulada.us-east-1.rds.amazonaws.com" &&
      output.db_wiring.port == 5432
    )
    error_message = "El anfitrión y el puerto deben salir de aws_db_instance (R34)."
  }

  assert {
    condition = (
      strcontains(local.user_data, "DB_HOST=\"tesis-spazia-prod-db.simulada.us-east-1.rds.amazonaws.com\"") &&
      strcontains(local.user_data, "DB_PORT=\"5432\"") &&
      strcontains(local.user_data, "DB_NAME=\"spazia\"") &&
      strcontains(local.user_data, "SPAZIA_DB_URL=jdbc:postgresql://$DB_HOST:$DB_PORT/$DB_NAME?sslmode=verify-full&sslrootcert=/etc/spazia/rds-ca.pem") &&
      strcontains(local.user_data, "--volume /etc/spazia/rds-ca.pem:/etc/spazia/rds-ca.pem:ro") &&
      strcontains(local.user_data, "SPAZIA_DB_APP_USER=spazia_app") &&
      strcontains(local.user_data, "SPAZIA_DB_OWNER_USER=spazia_owner")
    )
    error_message = "La plantilla debe armar SPAZIA_DB_URL con verify-full, montar la CA en solo lectura y fijar los usuarios (R34)."
  }

  assert {
    condition = (
      anytrue([for c in yamldecode(aws_ssm_document.issue_test_sessions[0].content).mainSteps[0].inputs.runCommand :
      strcontains(c, "CA=(--volume /etc/spazia/rds-ca.pem:/etc/spazia/rds-ca.pem:ro)")]) &&
      anytrue([for c in yamldecode(aws_ssm_document.issue_test_sessions[0].content).mainSteps[0].inputs.runCommand :
      strcontains(c, "docker run") && strcontains(c, "--env-file /run/spazia/core.env \"$${CA[@]}\"")])
    )
    error_message = "La orden de sesiones de prueba reutiliza SPAZIA_DB_URL con verify-full: debe montar la misma CA que el núcleo (R34, ADR-0011)."
  }

  assert {
    condition     = output.db_wiring.ca_bundle_url == "https://truststore.pki.rds.amazonaws.com/us-east-1/us-east-1-bundle.pem"
    error_message = "El paquete de CA debe ser el regional de RDS por HTTPS (R34)."
  }
}

run "r35_grupo_de_parametros_con_tres_parametros" {
  command = plan

  assert {
    condition     = aws_db_parameter_group.this[0].family == "postgres18"
    error_message = "El grupo debe ser de la familia postgres18 (R35)."
  }

  assert {
    condition = (
      length([for p in aws_db_parameter_group.this[0].parameter : p if p.name == "rds.force_ssl" && p.value == "1"]) == 1 &&
      length([for p in aws_db_parameter_group.this[0].parameter : p if p.name == "cron.database_name" && p.value == "spazia" && p.apply_method == "pending-reboot"]) == 1 &&
      length([for p in aws_db_parameter_group.this[0].parameter : p if p.name == "shared_preload_libraries" && strcontains(p.value, "pg_cron") && p.apply_method == "pending-reboot"]) == 1
    )
    error_message = "Deben existir rds.force_ssl=1, cron.database_name=spazia y shared_preload_libraries con pg_cron (R35)."
  }

  assert {
    condition     = startswith(aws_db_parameter_group.this[0].name_prefix, "tesis-spazia-prod-")
    error_message = "El grupo debe llevar el prefijo del proyecto."
  }
}

run "r35_sin_base_no_hay_grupo" {
  command = plan

  variables {
    db_mode = "container"
  }

  assert {
    condition     = length(aws_db_parameter_group.this) == 0
    error_message = "Sin base en RDS no debe haber grupo de parámetros."
  }
}

run "r38_base_nueva_activa_el_modo" {
  command = plan

  assert {
    condition     = local.db_bootstrap_active == true
    error_message = "Con auto y base nueva el modo debe estar activo (R38)."
  }
}

run "r38_base_restaurada_inactivo_con_auto" {
  command = plan

  variables {
    db_restore_snapshot_identifier = "spazia-prod-final-202611240900"
  }

  assert {
    condition     = local.db_bootstrap_active == false && output.db_wiring.master_secret_arn == ""
    error_message = "Con auto y base restaurada el modo debe estar inactivo y sin ARN (R38)."
  }
}

run "r38_punto_en_el_tiempo_inactivo_con_auto" {
  command = plan

  variables {
    db_restore_time                         = "2026-11-24T09:00:00Z"
    db_restore_source_automated_backups_arn = "arn:aws:rds:us-east-1:111111111111:auto-backup:ab-simulado"
  }

  assert {
    condition     = local.db_bootstrap_active == false
    error_message = "Con auto y restauración a un punto en el tiempo el modo debe estar inactivo (R38)."
  }
}

run "r38_always_fuerza_aun_restaurada" {
  command = plan

  variables {
    db_bootstrap                   = "always"
    db_restore_snapshot_identifier = "spazia-prod-final-202611240900"
  }

  assert {
    condition     = local.db_bootstrap_active == true
    error_message = "always debe activar el modo aun con base restaurada (R38)."
  }
}

run "r38_never_desactiva_aun_con_base_nueva" {
  command = plan

  variables {
    db_bootstrap = "never"
  }

  assert {
    condition     = local.db_bootstrap_active == false
    error_message = "never debe desactivar el modo aun con base nueva (R38)."
  }
}

run "r38_valor_invalido_falla" {
  command = plan

  variables {
    db_bootstrap = "siempre"
  }

  expect_failures = [var.db_bootstrap]
}

run "r39_sentencia_del_secreto_presente_con_arn_exacto" {
  command = plan

  assert {
    condition     = output.db_wiring.master_secret_arn == "arn:aws:secretsmanager:us-east-1:111111111111:secret:rds!db-simulado-AbCdEf"
    error_message = "Con el modo activo el ARN debe ser el del secreto administrado de la base (R39)."
  }

  assert {
    condition     = !strcontains(output.db_wiring.master_secret_arn, "*")
    error_message = "El ARN del secreto no debe llevar comodines (R39)."
  }

  assert {
    condition     = length(regexall("(?s)ReadDbMasterSecret.{0,120}secretsmanager:GetSecretValue.{0,120}local\\.db_master_secret_arn\\]", file("${path.module}/iam.tf"))) == 1
    error_message = "La sentencia ReadDbMasterSecret debe dar solo GetSecretValue sobre el ARN exacto (R39)."
  }

  assert {
    condition     = length(regexall("secretsmanager:\\*", file("${path.module}/iam.tf"))) == 0
    error_message = "El rol no debe llevar secretsmanager:* (R39)."
  }
}

run "r39_sentencia_ausente_sin_modo" {
  command = plan

  variables {
    db_bootstrap = "never"
  }

  assert {
    condition     = output.db_wiring.master_secret_arn == ""
    error_message = "Sin el modo activo no debe haber ARN ni sentencia (R39)."
  }
}

run "r40_plantilla_sin_set_x_ni_contrasenas_en_argumentos" {
  command = plan

  assert {
    condition     = !can(regex("set +-[a-z]*x", file("${path.module}/cloud-init/user-data.sh.tftpl")))
    error_message = "La plantilla no debe usar set -x (R40)."
  }

  assert {
    condition     = length(regexall("PGPASSWORD", local.user_data)) == 0
    error_message = "Ninguna contraseña debe ir en una variable de la línea de órdenes (R40)."
  }

  assert {
    condition     = length(regexall("(spazia_admin|--password[ =])", local.user_data)) == 0
    error_message = "La plantilla no debe contener contraseñas ni el usuario administrador (R40)."
  }

  assert {
    condition     = strcontains(local.user_data, "PGPASSFILE=\"$pgpass\" psql") && strcontains(local.user_data, "install -d -m 700 \"$WORK\"") && strcontains(local.user_data, "chmod 600 \"$1\"")
    error_message = "Las credenciales deben vivir en un directorio 0700 y archivos 0600 (R40)."
  }

  assert {
    condition     = strcontains(local.user_data, "Before=spazia-core.service") && strcontains(local.user_data, "RemainAfterExit=yes") && strcontains(local.user_data, "Restart=on-failure") && strcontains(local.user_data, "RestartSec=20")
    error_message = "spazia-db-init debe ser oneshot y preceder al núcleo (R37)."
  }

  assert {
    condition     = strcontains(local.user_data, "/run/spazia/db-ready") && strcontains(local.user_data, "parámetros de la base sin aplicar: reinicie la base")
    error_message = "Debe existir la marca db-ready y el mensaje de parámetros sin aplicar (R37)."
  }

  assert {
    condition     = length(local.user_data) <= 16384 && length(base64encode(local.user_data)) / 4 * 3 <= 16384
    error_message = "Los datos de usuario no deben pasar de 16384 bytes."
  }

  assert {
    condition     = length(base64gzip(local.user_data)) <= 12000
    error_message = "Los datos de usuario codificados (gzip y base64) deben quedar muy por debajo del tope de EC2 de 16384 bytes."
  }
}

run "adr0015_reportes_y_correo_llegan_al_nucleo" {
  command = plan

  assert {
    condition = (
      strcontains(local.user_data, "SPAZIA_REPORTS_BUCKET=tesis-spazia-prod-reports") &&
      !strcontains(local.user_data, "SPAZIA_MAIL_PROVIDER")
    )
    error_message = "El núcleo recibe el depósito de reportes; sin proveedor de correo no se declara variable de correo (ADR-0015, ADR-0016)."
  }

  assert {
    condition     = strcontains(file("${path.module}/iam.tf"), "/reports/*") && !strcontains(file("${path.module}/iam.tf"), "reports_bucket}/*")
    error_message = "El rol del núcleo solo escribe y lee el prefijo reports/ del depósito de reportes."
  }
}
