# Pruebas de LOTE-F5-08 (FE-49, FE-37): variables del IUV y de Telegram en los datos de usuario.
# Proveedor simulado: no llaman a AWS.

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

run "iuv_con_respaldo_y_telegram_solo_si_existe_el_parametro" {
  command = plan

  assert {
    condition     = strcontains(local.user_data, "SPAZIA_UVI_SOURCE=fallback") && !strcontains(local.user_data, "SPAZIA_UVI_URL=")
    error_message = "Por omisión el IUV usa el respaldo y no fija dirección (FE-49)."
  }

  assert {
    condition = (
      strcontains(local.user_data, "if aws ssm get-parameter --name \"$PARAMETER_PATH/telegram/token\" >/dev/null 2>&1; then")
      && strcontains(local.user_data, "SPAZIA_TELEGRAM_BOT_TOKEN_SECRET=$PARAMETER_PATH/telegram/token")
      && length(base64gzip(local.user_data)) <= 12000
    )
    error_message = "Telegram recibe solo el nombre del parámetro y solo si existe (FE-37)."
  }
}

run "iuv_con_direccion_propia" {
  command = plan

  variables {
    uvi_source = "senamhi"
    uvi_url    = "https://example.org/uvi"
  }

  assert {
    condition     = strcontains(local.user_data, "SPAZIA_UVI_SOURCE=senamhi") && strcontains(local.user_data, "SPAZIA_UVI_URL=https://example.org/uvi")
    error_message = "La fuente y la dirección del IUV se pueden fijar por variable."
  }
}
