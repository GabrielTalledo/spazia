# Contraseñas de los roles de la base (SPEC-007 R36, ADR-0009) con proveedor simulado.
# Los atributos de solo escritura no entran al plan ni al estado; se comprueba el texto.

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
}

variables {
  adopt_account_budget       = false
  environment                = "prod"
  budget_notification_emails = ["tesista@example.com"]
}

run "r36_contrasenas_securestring_de_solo_escritura" {
  command = plan

  assert {
    condition = alltrue([
      for k in ["owner", "app"] :
      aws_ssm_parameter.db_role_password[k].type == "SecureString" &&
      aws_ssm_parameter.db_role_password[k].value_wo_version == 1 &&
      aws_ssm_parameter.db_role_password[k].tags["spazia:protected"] == "true"
    ])
    error_message = "Las contraseñas deben ser SecureString, con value_wo_version 1 y spazia:protected (R36)."
  }

  assert {
    condition = (
      aws_ssm_parameter.db_role_password["owner"].name == "/tesis-spazia/prod/db/owner-password" &&
      aws_ssm_parameter.db_role_password["app"].name == "/tesis-spazia/prod/db/app-password"
    )
    error_message = "Los nombres deben ser /tesis-spazia/prod/db/owner-password y app-password (R36)."
  }

  assert {
    condition     = length(regexall("(?m)^\\s*value\\s*=", file("${path.module}/db_passwords.tf"))) == 0 && length(regexall("value_wo\\s*=", file("${path.module}/db_passwords.tf"))) == 1
    error_message = "El recurso no debe llevar value; solo value_wo (R36)."
  }

  assert {
    condition     = length(regexall("prevent_destroy\\s*=\\s*true", file("${path.module}/db_passwords.tf"))) == 1
    error_message = "Las contraseñas deben llevar prevent_destroy (R36)."
  }

  assert {
    condition     = length(regexall("length\\s*=\\s*40", file("${path.module}/db_passwords.tf"))) == 1 && length(regexall("special\\s*=\\s*false", file("${path.module}/db_passwords.tf"))) == 1
    error_message = "Las contraseñas deben ser alfanuméricas de 40 caracteres (R36)."
  }

  assert {
    condition     = !contains(local.externally_loaded_parameter_names, "/tesis-spazia/prod/db/connection")
    error_message = "db/connection ya no lo carga el tesista (ADR-0009)."
  }
}

run "r36_rotar_sube_la_version" {
  command = plan

  variables {
    db_role_password_version = 2
  }

  assert {
    condition     = aws_ssm_parameter.db_role_password["app"].value_wo_version == 2
    error_message = "db_role_password_version debe propagarse a value_wo_version."
  }
}

run "adr0020_claves_de_baja_securestring_de_solo_escritura" {
  command = plan

  assert {
    condition = (
      aws_ssm_parameter.unsubscribe_hmac["k1"].name == "/tesis-spazia/prod/email/unsubscribe-hmac/k1" &&
      aws_ssm_parameter.unsubscribe_hmac["k1"].type == "SecureString" &&
      aws_ssm_parameter.unsubscribe_hmac["k1"].tags["spazia:protected"] == "true" &&
      output.unsubscribe_hmac_active_kid == "k1"
    )
    error_message = "La clave de la baja es SecureString protegida en /tesis-spazia/prod/email/unsubscribe-hmac/k1 (ADR-0020)."
  }

  assert {
    condition     = length(regexall("(?m)^\\s*value\\s*=", file("${path.module}/email_unsubscribe.tf"))) == 0 && length(regexall("prevent_destroy\\s*=\\s*true", file("${path.module}/email_unsubscribe.tf"))) == 1
    error_message = "La clave de la baja solo lleva value_wo y prevent_destroy: nunca entra al estado."
  }
}

run "spec022_clave_maestra_de_webhooks" {
  command = plan

  assert {
    condition = (
      aws_ssm_parameter.webhook_kek.name == "/tesis-spazia/prod/integration/webhook-kek" &&
      aws_ssm_parameter.webhook_kek.type == "SecureString" &&
      aws_ssm_parameter.webhook_kek.value_wo_version == 1 &&
      aws_ssm_parameter.webhook_kek.tags["spazia:protected"] == "true"
    )
    error_message = "La clave maestra de webhooks es SecureString protegida en /tesis-spazia/prod/integration/webhook-kek (SPEC-022)."
  }

  # SecretCipher exige 32 bytes tras decodificar: base64sha256 los garantiza.
  assert {
    condition = (
      length(regexall("(?m)^\\s*value\\s*=", file("${path.module}/webhook_kek.tf"))) == 0 &&
      length(regexall("value_wo\\s*=\\s*base64sha256\\(ephemeral\\.random_password\\.webhook_kek\\.result\\)", file("${path.module}/webhook_kek.tf"))) == 1 &&
      length(regexall("prevent_destroy\\s*=\\s*true", file("${path.module}/webhook_kek.tf"))) == 1
    )
    error_message = "La clave maestra solo lleva value_wo (base64 de 32 bytes, efímera) y prevent_destroy."
  }
}
