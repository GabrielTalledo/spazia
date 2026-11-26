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

run "adr0013_fotos_incoming_caduca_y_media_solo_cdn" {
  command = plan

  variables {
    photo_upload_origins = ["https://d111111abcdef8.cloudfront.net"]
  }

  assert {
    condition     = [for r in aws_s3_bucket_lifecycle_configuration.photos.rule : r.id] == ["incoming-expiry", "media-noncurrent-expiry"]
    error_message = "Debe haber caducidad de incoming/ y de versiones antiguas de media/."
  }

  assert {
    condition     = one([for r in aws_s3_bucket_lifecycle_configuration.photos.rule : r if r.id == "incoming-expiry"]).noncurrent_version_expiration[0].noncurrent_days == 1
    error_message = "Los originales con EXIF no sobreviven como versión no vigente."
  }

  assert {
    condition = (
      anytrue([for s in jsondecode(aws_s3_bucket_policy.photos.policy).Statement : s.Effect == "Deny" && s.Condition.Bool["aws:SecureTransport"] == "false"]) &&
      anytrue([for s in jsondecode(aws_s3_bucket_policy.photos.policy).Statement : s.Effect == "Allow" && endswith(s.Resource, "/media/*") && s.Action == "s3:GetObject"])
    )
    error_message = "Fotos: TLS obligatorio y lectura de la CDN solo sobre media/*."
  }

  assert {
    condition     = length(aws_s3_bucket_cors_configuration.photos) == 1 && one(aws_s3_bucket_cors_configuration.photos[0].cors_rule).allowed_methods == toset(["PUT"])
    error_message = "CORS solo para PUT desde los orígenes declarados."
  }

  assert {
    condition     = !contains(keys(aws_s3_bucket_policy.this), "photos")
    error_message = "La política de fotos es propia (photos.tf)."
  }
}

run "adr0013_sin_origenes_no_hay_cors" {
  command = plan

  assert {
    condition     = length(aws_s3_bucket_cors_configuration.photos) == 0
    error_message = "Sin orígenes declarados no se crea CORS."
  }
}

run "aud_f1_13_alarma_de_updatecertificate_fuera_del_nucleo" {
  command = plan

  assert {
    condition = (
      jsondecode(aws_cloudwatch_event_rule.iot_certificate_update.event_pattern).detail.eventName == ["UpdateCertificate"] &&
      jsondecode(aws_cloudwatch_event_rule.iot_certificate_update.event_pattern).detail.userIdentity.arn[0]["anything-but"].prefix == "arn:aws:sts::111111111111:assumed-role/tesis-spazia-prod-core-role/"
    )
    error_message = "La regla avisa de UpdateCertificate que no venga del rol del núcleo (ADR-0014)."
  }
}
