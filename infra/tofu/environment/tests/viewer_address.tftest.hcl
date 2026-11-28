# Pruebas de F4-04 (R10): la baja de correos limita por IP con CloudFront-Viewer-Address, que la política
# administrada AllViewerAndCloudFrontHeaders-2022-06 reenvía al núcleo. Proveedor simulado: no llaman a AWS.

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
  environment   = "prod"
  power_on      = true
  mail_provider = "resend"
  mail_from     = "Spazia <avisos@example.com>"
}

run "r10_api_reenvia_la_ip_del_visitante" {
  command = plan

  assert {
    condition = alltrue([
      for b in aws_cloudfront_distribution.web[0].ordered_cache_behavior :
      b.origin_request_policy_id == "33f36d7e-f396-46d9-90e0-52428a34d9dc"
      && b.cache_policy_id == "4135ea2d-6df8-44a3-9df3-4b5a84be39ad"
      if b.path_pattern == "/api/*"
    ]) && anytrue([for b in aws_cloudfront_distribution.web[0].ordered_cache_behavior : b.path_pattern == "/api/*"])
    error_message = "/api/* usa AllViewerAndCloudFrontHeaders-2022-06 (incluye CloudFront-Viewer-Address) y sigue sin caché."
  }
}

run "r10_core_env_confia_en_la_ip_solo_con_secreto_de_origen" {
  command = plan

  assert {
    condition = (
      strcontains(local.user_data, "SPAZIA_TRUST_CLOUDFRONT_VIEWER_ADDRESS=true")
      && strcontains(local.user_data, "echo \"SPAZIA_ORIGIN_SECRET_ENABLED=true\"")
    )
    error_message = "core.env confía en CloudFront-Viewer-Address junto con el secreto de origen activo."
  }

  assert {
    condition     = !strcontains(local.user_data, "SPAZIA_MAIL_UNSUBSCRIBE_PREVIOUS_KIDS=")
    error_message = "Los kids previos de la baja quedan sin definir hasta la primera rotación."
  }

  assert {
    condition     = length(local.user_data) <= 16384 && length(base64gzip(local.user_data)) <= 12000
    error_message = "Los datos de usuario siguen dentro del tope de EC2."
  }
}
