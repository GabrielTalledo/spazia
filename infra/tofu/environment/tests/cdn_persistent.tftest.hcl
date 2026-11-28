# Pruebas del entorno de prod (SPEC-007 R13 a R16, R19 a R25 y R30) con proveedor simulado:
# no llaman a AWS. Solo se afirma sobre valores conocidos en el plan.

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
  environment                  = "prod"
  alarm_cpu_credit_balance_min = 17
}

run "adr0010_cdn_persiste_con_el_nucleo_apagado" {
  command = plan

  variables {
    power_on       = false
    cdn_persistent = true
  }

  assert {
    condition     = length(aws_cloudfront_distribution.web) == 1 && length(aws_cloudfront_function.out_of_service) == 1
    error_message = "La CDN y la función de 503 existen aunque el entorno esté apagado (ADR-0010)."
  }

  assert {
    condition     = length(aws_eip.core) == 0 && length(aws_autoscaling_group.core) == 0 && length(aws_wafv2_web_acl.this) == 0 && length(aws_db_instance.this) == 0
    error_message = "Apagado no quedan núcleo, IP, base ni WAF."
  }

  assert {
    condition     = toset([for o in aws_cloudfront_distribution.web[0].origin : o.origin_id]) == toset(["web"])
    error_message = "Sin núcleo no hay origen del núcleo ni cabecera secreta."
  }

  assert {
    condition = alltrue([
      for b in aws_cloudfront_distribution.web[0].ordered_cache_behavior :
      b.target_origin_id == "web" && length(b.function_association) == 1
    ])
    error_message = "Las rutas del núcleo se atienden en el borde con la función de 503."
  }

  assert {
    condition     = jsondecode(aws_ssm_parameter.state.value).power_on == false && jsondecode(aws_ssm_parameter.state.value).cdn_persistent == true
    error_message = "El estado publica el núcleo apagado y la CDN persistente."
  }

  assert {
    condition     = length(aws_ssm_document.issue_test_sessions) == 0
    error_message = "El documento de sesiones de prueba solo existe con el núcleo encendido."
  }
}

run "adr0010_encendido_apunta_al_nucleo_sin_funcion" {
  command = plan

  variables {
    power_on       = true
    cdn_persistent = true
  }

  assert {
    condition = alltrue([
      for b in aws_cloudfront_distribution.web[0].ordered_cache_behavior :
      b.target_origin_id == "core" && length(b.function_association) == 0
    ])
    error_message = "Encendido, las rutas del núcleo van a su origen sin función."
  }

  assert {
    condition     = length(aws_ssm_document.issue_test_sessions) == 1
    error_message = "Encendido existe el documento de sesiones de prueba (ADR-0011)."
  }

  assert {
    condition     = length(aws_cloudfront_function.out_of_service) == 1
    error_message = "Encendido la función de 503 sigue creada y solo se desasocia: borrarla en uso da 409 FunctionInUse."
  }
}

# LOTE-F4-08: abrir y cerrar la ventana no crea ni borra la función de 503, solo su asociación.
run "lote_f4_08_funcion_503_independiente_de_power_on" {
  command = plan

  variables {
    power_on       = false
    cdn_persistent = true
  }

  assert {
    condition     = length(aws_cloudfront_function.out_of_service) == 1 && aws_cloudfront_function.out_of_service[0].name == "tesis-spazia-prod-out-of-service"
    error_message = "Apagado, la función de 503 conserva su dirección y nombre."
  }
}

run "lote_f4_08_cdn_sin_persistir_sin_funcion" {
  command = plan

  variables {
    power_on       = false
    cdn_persistent = false
  }

  assert {
    condition     = length(aws_cloudfront_distribution.web) == length(aws_cloudfront_function.out_of_service)
    error_message = "La función de 503 vive exactamente lo que vive la distribución."
  }
}

run "adr0013_fotos_firmadas_solo_con_clave_publica" {
  command = plan

  variables {
    power_on                     = true
    cdn_persistent               = true
    photo_signing_public_key_pem = "-----BEGIN PUBLIC KEY-----\nMIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAsimulada\n-----END PUBLIC KEY-----"
  }

  assert {
    condition     = length(aws_cloudfront_key_group.photos) == 1 && length(aws_cloudfront_public_key.photos) == 1
    error_message = "Con clave pública existe el grupo de claves."
  }

  assert {
    condition = anytrue([
      for b in aws_cloudfront_distribution.web[0].ordered_cache_behavior :
      b.path_pattern == "/media/*" && b.viewer_protocol_policy == "https-only" && length(b.trusted_key_groups) == 1 && length(setsubtract(b.allowed_methods, ["GET", "HEAD"])) == 0
    ])
    error_message = "/media/* exige URL firmada y solo admite lectura."
  }
}

run "adr0013_clave_invalida_falla" {
  command = plan

  variables {
    photo_signing_public_key_pem = "no es una clave"
  }

  expect_failures = [var.photo_signing_public_key_pem]
}

run "aud_f1_13_el_nucleo_no_borra_ni_crea_en_iot" {
  command = plan

  variables {
    power_on = true
  }

  assert {
    condition = !anytrue(flatten([
      for s in data.aws_iam_policy_document.core.statement :
      [for a in s.actions : startswith(a, "iot:Create") || startswith(a, "iot:Delete") || startswith(a, "iot:Attach")]
    ]))
    error_message = "El rol del núcleo no crea, adjunta ni borra recursos de IoT."
  }

  assert {
    condition = alltrue([
      for s in data.aws_iam_policy_document.core.statement :
      !contains(s.actions, "ssm:PutParameter") || alltrue([for r in s.resources : endswith(r, "/test-sessions/*")])
    ])
    error_message = "ssm:PutParameter solo en /test-sessions/ (ADR-0011)."
  }
}
