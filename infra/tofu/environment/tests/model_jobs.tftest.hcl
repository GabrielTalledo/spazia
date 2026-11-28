# Pruebas de LOTE-F4-06 (SPEC-023, ADR-0021): rol de la URL prefirmada de IoT Jobs, paso del rol solo hacia IoT,
# lectura del vencimiento de certificados y variables del núcleo. Proveedor simulado: no llaman a AWS.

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

run "rol_de_jobs_con_limite_y_prefijo" {
  command = plan

  assert {
    condition = (
      length(aws_iam_role.jobs_presign) == 1
      && aws_iam_role.jobs_presign[0].name == "tesis-spazia-prod-jobs-presign"
      && aws_iam_role.jobs_presign[0].permissions_boundary == local.boundary_arn
    )
    error_message = "El rol de la URL prefirmada lleva el prefijo del proyecto y el límite de permisos."
  }

  assert {
    condition = (
      one(data.aws_iam_policy_document.jobs_presign_assume.statement[0].principals).identifiers == toset(["iot.amazonaws.com"])
      && one(data.aws_iam_policy_document.jobs_presign_assume.statement[0].condition).variable == "aws:SourceAccount"
      && one(data.aws_iam_policy_document.jobs_presign_assume.statement[0].condition).values == tolist(["111111111111"])
    )
    error_message = "Solo IoT de la cuenta propia asume el rol (confused deputy)."
  }

  assert {
    condition = (
      length(data.aws_iam_policy_document.jobs_presign.statement) == 1
      && data.aws_iam_policy_document.jobs_presign.statement[0].actions == toset(["s3:GetObject"])
      && data.aws_iam_policy_document.jobs_presign.statement[0].resources == toset(["arn:aws:s3:::tesis-spazia-prod-artifacts/models/*"])
    )
    error_message = "El rol de Jobs solo lee models/* del depósito de artefactos."
  }
}

run "nucleo_pasa_el_rol_solo_a_iot_y_lee_vencimientos" {
  command = plan

  assert {
    condition = anytrue([
      for s in data.aws_iam_policy_document.core_iot_jobs.statement :
      s.actions == toset(["iam:PassRole"])
      && s.resources == toset(["arn:aws:iam::111111111111:role/tesis-spazia-prod-jobs-presign"])
      && one(s.condition).variable == "iam:PassedToService"
      && one(s.condition).values == tolist(["iot.amazonaws.com"])
    ])
    error_message = "iam:PassRole solo del rol de Jobs y solo hacia iot.amazonaws.com."
  }

  assert {
    condition = anytrue([
      for s in data.aws_iam_policy_document.core_iot_jobs.statement :
      s.actions == toset(["iot:DescribeCertificate"])
      && s.resources == toset(["arn:aws:iot:us-east-1:111111111111:cert/*"])
    ])
    error_message = "cert_expiry lee el vencimiento solo con iot:DescribeCertificate sobre certificados de la región."
  }

  assert {
    condition = alltrue(flatten([
      for doc in [data.aws_iam_policy_document.core, data.aws_iam_policy_document.core_iot_jobs] : [
        for s in doc.statement : [for a in s.actions : !can(regex("^(iam:\\*|iam:PassRole|iot:\\*|\\*)$", a)) || (a == "iam:PassRole" && length(s.resources) == 1)]
      ]
    ]))
    error_message = "Sin comodines administrativos y un solo rol pasable."
  }
}

run "nucleo_recibe_variables_de_modelos" {
  command = plan

  assert {
    condition = strcontains(
      local.user_data,
      "printf 'SPAZIA_%s\\n' ARTIFACTS_BUCKET=tesis-spazia-prod-artifacts AWS_ACCOUNT_ID=111111111111 JOBS_PRESIGN_ROLE_ARN=arn:aws:iam::111111111111:role/tesis-spazia-prod-jobs-presign"
    )
    error_message = "core.env lleva SPAZIA_ARTIFACTS_BUCKET, SPAZIA_AWS_ACCOUNT_ID y SPAZIA_JOBS_PRESIGN_ROLE_ARN."
  }

  assert {
    condition     = length(base64gzip(local.user_data)) <= 12000
    error_message = "Los datos de usuario siguen dentro del tope de EC2."
  }
}

run "clave_publica_de_firma_legible_por_el_nucleo" {
  command = plan

  assert {
    condition = anytrue([
      for s in data.aws_iam_policy_document.core.statement :
      contains(s.actions, "ssm:GetParameter")
      && contains(s.resources, "arn:aws:ssm:us-east-1:111111111111:parameter${local.persistent.parameter_path}/*")
    ])
    error_message = "El núcleo lee <parameter_path>/model-signing/public-key (String, sin descifrado)."
  }

  assert {
    condition     = local.persistent.parameter_path == "/tesis-spazia/prod"
    error_message = "La ruta de parámetros del núcleo es /tesis-spazia/<env>, la misma donde vive la clave pública."
  }
}

run "apagado_sin_rol_de_jobs" {
  command = plan

  variables {
    power_on = false
  }

  assert {
    condition     = length(aws_iam_role.jobs_presign) == 0 && length(aws_iam_role_policy.jobs_presign) == 0
    error_message = "Con el entorno apagado no hay rol de Jobs, como el del núcleo."
  }
}
