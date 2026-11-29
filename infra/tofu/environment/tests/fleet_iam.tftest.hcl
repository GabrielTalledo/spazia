# Pruebas del IAM de flota del núcleo (SPEC-027, ADR-0014, ADR-0028): el núcleo no crea, adjunta ni separa en IoT.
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

run "nucleo_sin_emitir_ni_adjuntar" {
  command = plan

  assert {
    condition = alltrue(flatten([
      for doc in [data.aws_iam_policy_document.core, data.aws_iam_policy_document.core_iot_jobs, data.aws_iam_policy_document.core_iot_fleet] : [
        for s in doc.statement : [
          for a in s.actions : !can(regex("^iot:(\\*|Create(Certificate|Keys|Thing|Policy)|Attach|Detach|Delete)", a))
        ]
      ]
    ]))
    error_message = "El rol del núcleo no tiene Create*, Attach*, Detach* ni Delete* de identidad en IoT (ADR-0014, ADR-0028)."
  }

  # Solo las operaciones de Jobs que el núcleo llama (AwsJobsGateway): crear, cancelar y leer la ejecución.
  assert {
    condition = toset(flatten([
      for doc in [data.aws_iam_policy_document.core, data.aws_iam_policy_document.core_iot_jobs, data.aws_iam_policy_document.core_iot_fleet] : [
        for s in doc.statement : [for a in s.actions : a if can(regex("^iot:.*(Job|ThingGroup)", a))]
      ]
    ])) == toset(["iot:CreateJob", "iot:CancelJob", "iot:CancelJobExecution", "iot:DescribeJobExecution"])
    error_message = "El rol del núcleo solo crea y cancela trabajos, cancela y lee ejecuciones de IoT Jobs, sin grupos de cosas."
  }

  # CancelJobExecution (F5-04) acotado a los trabajos del proyecto y a las cosas, nunca a «*».
  assert {
    condition = anytrue([
      for s in data.aws_iam_policy_document.core_iot_jobs.statement :
      contains(s.actions, "iot:CancelJobExecution")
      && s.resources == toset([
        "arn:aws:iot:us-east-1:111111111111:job/tesis-spazia-*",
        "arn:aws:iot:us-east-1:111111111111:thing/*",
      ])
    ])
    error_message = "iot:CancelJobExecution solo sobre job/tesis-spazia-* y thing/* de la cuenta y región."
  }
}

run "flota_acotada_al_proyecto" {
  command = plan

  assert {
    condition = alltrue(flatten([
      for s in data.aws_iam_policy_document.core_iot_fleet.statement : [for r in s.resources : r != "*"]
    ]))
    error_message = "Ninguna sentencia de flota usa un recurso comodín total."
  }

  assert {
    condition = anytrue([
      for s in data.aws_iam_policy_document.core_iot_fleet.statement :
      s.actions == toset(["iot:Publish"])
      && s.resources == toset(["arn:aws:iot:us-east-1:111111111111:topic/tesis-spazia/prod/v1/*/cert/issued"])
    ])
    error_message = "El núcleo solo publica además en cert/issued."
  }

  assert {
    condition     = length(aws_iam_role_policy.core_iot_fleet) == 1
    error_message = "Con el entorno encendido existe la política de flota."
  }
}

run "apagado_sin_politica_de_flota" {
  command = plan

  variables {
    power_on = false
  }

  assert {
    condition     = length(aws_iam_role_policy.core_iot_fleet) == 0
    error_message = "Con el entorno apagado no hay rol del núcleo ni sus políticas."
  }
}
