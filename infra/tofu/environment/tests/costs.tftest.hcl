# Pruebas de LOTE-F4-03 (FE-93, SPEC-020 §2.2): lectura de AWS/Billing por el núcleo con una política aparte,
# solo lectura de métricas y solo us-east-1. Proveedor simulado: no llaman a AWS.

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

run "nucleo_lee_facturacion_solo_en_us_east_1" {
  command = plan

  assert {
    condition = (
      length(data.aws_iam_policy_document.core_costs.statement) == 1
      && data.aws_iam_policy_document.core_costs.statement[0].actions == toset(["cloudwatch:GetMetricData", "cloudwatch:ListMetrics"])
      && one(data.aws_iam_policy_document.core_costs.statement[0].condition).variable == "aws:RequestedRegion"
      && one(data.aws_iam_policy_document.core_costs.statement[0].condition).values == tolist(["us-east-1"])
    )
    error_message = "La política de costos solo lee métricas (GetMetricData, ListMetrics) y solo en us-east-1."
  }

  assert {
    condition     = length(aws_iam_role_policy.core_costs) == 1 && aws_iam_role_policy.core_costs[0].name == "tesis-spazia-prod-core-role-costs"
    error_message = "La lectura de costos va en una política propia del rol del núcleo, con el prefijo del proyecto."
  }

  assert {
    condition     = strcontains(local.user_data, "SPAZIA_COSTS_CLOUD_SOURCE=cloudwatch")
    error_message = "core.env activa la fuente de costo de nube de CloudWatch."
  }

  assert {
    condition     = length(base64gzip(local.user_data)) <= 12000
    error_message = "Los datos de usuario siguen dentro del tope de EC2."
  }
}

run "apagado_sin_politica_de_costos" {
  command = plan

  variables {
    power_on = false
  }

  assert {
    condition     = length(aws_iam_role_policy.core_costs) == 0
    error_message = "Con el entorno apagado no hay política de costos, como el rol del núcleo."
  }
}
