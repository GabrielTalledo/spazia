# LOTE-F4-08: el núcleo de prod arranca con el proveedor del asistente activo (SPEC del asistente v2,
# DPR-036); sin la variable, application.yml cae en «none» y todo el asistente responde 409.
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

run "nucleo_con_proveedor_del_asistente" {
  command = plan

  assert {
    condition     = strcontains(local.user_data, "SPAZIA_ASSISTANT_PROVIDER=http")
    error_message = "core.env debe activar el proveedor http del asistente en la nube; «none» deja la plataforma sin IA."
  }
}
