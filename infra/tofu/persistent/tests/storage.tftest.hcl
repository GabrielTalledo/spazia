# Pruebas de colas, depósitos, repositorio y parámetros de prod (SPEC-007 R4 a R7)
# con proveedor simulado: no llaman a AWS. prevent_destroy no es un atributo del
# plan, así que se comprueba sobre el texto de la configuración.

mock_provider "aws" {
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_partition" {
    defaults = { partition = "aws" }
  }
  mock_data "aws_region" {
    defaults = { region = "us-east-1" }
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

mock_provider "random" {
  mock_resource "random_password" {
    defaults = { result = "valorsimuladoconlongituddecuarentayochocaracteres00" }
  }
}

variables {
  adopt_account_budget       = false
  environment                = "prod"
  budget_notification_emails = ["avisos@example.com"]
}

run "r4_colas_con_retencion_dlq_y_cifrado" {
  command = plan

  assert {
    condition = (
      aws_sqs_queue.ingest.name == "tesis-spazia-prod-ingest" &&
      aws_sqs_queue.ingest_dlq.name == "tesis-spazia-prod-ingest-dlq" &&
      aws_sqs_queue.ingest.message_retention_seconds == 1209600 &&
      aws_sqs_queue.ingest_dlq.message_retention_seconds == 1209600
    )
    error_message = "Las dos colas deben retener 14 días (VI-04)."
  }

  assert {
    condition     = jsondecode(aws_sqs_queue.ingest.redrive_policy).maxReceiveCount == 5
    error_message = "maxReceiveCount debe ser 5."
  }

  assert {
    condition     = aws_sqs_queue.ingest.sqs_managed_sse_enabled && aws_sqs_queue.ingest_dlq.sqs_managed_sse_enabled
    error_message = "Las colas deben cifrarse en reposo."
  }

  assert {
    condition     = aws_sqs_queue.ingest.tags["spazia:protected"] == "true" && aws_sqs_queue.ingest_dlq.tags["spazia:protected"] == "true"
    error_message = "Las colas deben llevar spazia:protected=true."
  }

  assert {
    condition     = length(regexall("prevent_destroy[[:space:]]*=[[:space:]]*true", file("${path.module}/queues.tf"))) == 2
    error_message = "Las dos colas deben tener prevent_destroy = true."
  }
}

run "r5_depositos_cifrados_sin_acceso_publico_y_con_tls" {
  command = plan

  assert {
    condition = toset([for b in aws_s3_bucket.this : b.bucket]) == toset([
      "tesis-spazia-prod-web", "tesis-spazia-prod-artifacts", "tesis-spazia-prod-backups", "tesis-spazia-prod-photos",
      "tesis-spazia-prod-reports",
    ])
    error_message = "Deben existir los cinco depósitos: web, artefactos, respaldos, fotos y reportes."
  }

  assert {
    condition     = alltrue([for b in aws_s3_bucket.this : b.tags["spazia:protected"] == "true"])
    error_message = "Todos los depósitos deben llevar spazia:protected=true."
  }

  assert {
    condition = alltrue([
      for p in aws_s3_bucket_public_access_block.this :
      p.block_public_acls && p.block_public_policy && p.ignore_public_acls && p.restrict_public_buckets
    ])
    error_message = "Todos los depósitos deben bloquear el acceso público."
  }

  assert {
    condition = alltrue([
      for k, p in aws_s3_bucket_policy.this :
      anytrue([
        for s in jsondecode(p.policy).Statement :
        s.Effect == "Deny" && s.Condition.Bool["aws:SecureTransport"] == "false"
      ])
    ])
    error_message = "Todos los depósitos deben exigir TLS."
  }

  assert {
    condition = alltrue([
      for e in aws_s3_bucket_server_side_encryption_configuration.this :
      one(one(e.rule).apply_server_side_encryption_by_default).sse_algorithm == "AES256"
    ])
    error_message = "Todos los depósitos deben cifrarse en reposo."
  }

  assert {
    condition     = one(aws_s3_bucket_versioning.this["backups"].versioning_configuration).status == "Enabled"
    error_message = "El depósito de respaldos debe estar versionado."
  }

  assert {
    condition     = one([for r in aws_s3_bucket_lifecycle_configuration.backups.rule : one(r.expiration).days if r.id == "weekly-dumps-retention"]) == 28
    error_message = "Con weekly_dumps_kept = 4, los volcados semanales caducan a los 28 días (DLT-008)."
  }

  assert {
    condition     = one([for r in aws_s3_bucket_lifecycle_configuration.backups.rule : one(r.expiration).days if r.id == "daily-dumps-retention"]) == 7
    error_message = "Los volcados diarios se conservan 7 días por defecto (DLT-008)."
  }

  assert {
    condition     = length(aws_s3_bucket_replication_configuration.backups) == 0 && length(aws_iam_role.backups_replication) == 0
    error_message = "Sin backup_offsite no hay copia fuera de la cuenta (DAT-01 queda [NO VERIFICADO])."
  }

  assert {
    condition     = length(regexall("prevent_destroy[[:space:]]*=[[:space:]]*true", file("${path.module}/storage.tf"))) == 1
    error_message = "Los depósitos deben tener prevent_destroy = true."
  }

  # La web solo la lee la CDN por control de acceso de origen.
  assert {
    condition = anytrue([
      for s in jsondecode(aws_s3_bucket_policy.this["web"].policy).Statement :
      s.Effect == "Allow" && s.Principal.Service == "cloudfront.amazonaws.com" && s.Action == "s3:GetObject"
    ])
    error_message = "El depósito de la web debe admitir la lectura de la CDN."
  }

  assert {
    condition = !anytrue([
      for k, p in aws_s3_bucket_policy.this :
      anytrue([for s in jsondecode(p.policy).Statement : s.Effect == "Allow" && k != "web"])
    ])
    error_message = "Solo la web admite una sentencia de lectura de la CDN."
  }
}

run "r6_repositorio_de_imagenes" {
  command = plan

  assert {
    condition = (
      aws_ecr_repository.core.name == "tesis-spazia-prod-core" &&
      aws_ecr_repository.core.image_tag_mutability == "IMMUTABLE" &&
      one(aws_ecr_repository.core.image_scanning_configuration).scan_on_push
    )
    error_message = "El repositorio debe tener etiquetas inmutables y análisis al subir."
  }

  assert {
    condition     = jsondecode(aws_ecr_lifecycle_policy.core.policy).rules[0].selection.countNumber == 10
    error_message = "El ciclo de vida debe conservar 10 imágenes."
  }

  assert {
    condition     = aws_ecr_repository.core.tags["spazia:protected"] == "true" && length(regexall("prevent_destroy[[:space:]]*=[[:space:]]*true", file("${path.module}/ecr.tf"))) == 1
    error_message = "El repositorio debe ser spazia:protected con prevent_destroy."
  }
}

run "r6_menos_de_dos_imagenes_falla" {
  command = plan

  variables {
    image_versions_kept = 1
  }

  expect_failures = [var.image_versions_kept]
}

run "r7_cabecera_secreta_con_dos_valores_y_solo_nombres_de_los_demas" {
  command = plan

  assert {
    condition = (
      aws_ssm_parameter.origin_verify.name == "/tesis-spazia/prod/edge/origin-verify" &&
      aws_ssm_parameter.origin_verify.type == "SecureString"
    )
    error_message = "La cabecera debe guardarse cifrada en /tesis-spazia/prod/edge/origin-verify."
  }

  assert {
    condition     = toset(keys(jsondecode(aws_ssm_parameter.origin_verify.value))) == toset(["current", "next"])
    error_message = "El secreto debe tener el valor vigente y el siguiente."
  }

  assert {
    condition     = length(random_password.origin_verify) == 2 && alltrue([for p in random_password.origin_verify : p.length == 48])
    error_message = "Los dos valores se generan en la IaC con 48 caracteres."
  }

  assert {
    condition     = toset(keys(aws_ssm_parameter.image)) == toset(["current", "previous"])
    error_message = "Solo los resúmenes de imagen se declaran como parámetros no secretos."
  }

  assert {
    condition = alltrue([
      for k, p in aws_ssm_parameter.image : p.type == "String" && p.tags["spazia:protected"] == "true"
    ])
    error_message = "Los parámetros de imagen deben ser String y spazia:protected."
  }

  # Los secretos de §2.11 son solo nombres: no existe recurso que los cree.
  assert {
    condition = (
      length(output.parameter_names.externally_added) == 3 &&
      alltrue([for n in output.parameter_names.externally_added : startswith(n, "/tesis-spazia/prod/")])
    )
    error_message = "La IaC solo debe declarar los nombres de los secretos que carga el tesista."
  }

  assert {
    condition     = length(regexall("resource \"aws_ssm_parameter\"", file("${path.module}/parameters.tf"))) == 2
    error_message = "parameters.tf solo debe crear la cabecera y los resúmenes de imagen."
  }
}
