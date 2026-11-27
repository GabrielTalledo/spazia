# Pruebas de la política de cabeceras de la web en la CDN (SPEC-003 R35, §2.6) con
# proveedor simulado: no llaman a AWS. Los valores esperados se escriben aquí desde
# §2.6; el hash se toma del archivo único de la CSP, no de la configuración.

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
}

mock_provider "aws" {
  alias = "us_east_1"
}

variables {
  environment                  = "test"
  alarm_cpu_credit_balance_min = 10
}

run "web_headers_match_section_2_6" {
  command = plan

  variables {
    power_on = true
  }

  assert {
    condition     = length(aws_cloudfront_response_headers_policy.web) == 1
    error_message = "Con la CDN encendida debe existir una política de cabeceras de la web."
  }

  assert {
    condition     = aws_cloudfront_response_headers_policy.web[0].name == "tesis-spazia-test-web-headers"
    error_message = "El nombre debe seguir tesis-spazia-<entorno>-<recurso>."
  }

  assert {
    condition = (
      aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].content_security_policy[0].content_security_policy
      == "default-src 'self'; script-src 'self' ${one([for s in flatten([for d in jsondecode(file("../../../frontend/csp/content-security-policy.json")).directives : d.sources if d.name == "script-src"]) : s if startswith(s, "'sha256-")])}; style-src 'self'; img-src 'self' data: blob:; connect-src 'self'; font-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'; object-src 'none'"
    )
    error_message = "La CSP no coincide con §2.6 y el hash del archivo único."
  }

  assert {
    condition     = can(regex("; script-src 'self' 'sha256-[A-Za-z0-9+/]{43}=';", aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].content_security_policy[0].content_security_policy))
    error_message = "script-src debe llevar solo 'self' y un hash SHA-256 en base64."
  }

  assert {
    condition     = !strcontains(aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].content_security_policy[0].content_security_policy, "unsafe-inline")
    error_message = "La CSP no admite 'unsafe-inline'."
  }

  assert {
    condition     = aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].content_security_policy[0].override
    error_message = "La CSP debe sobrescribir la del origen."
  }

  assert {
    condition = (
      aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].strict_transport_security[0].access_control_max_age_sec == 31536000
      && aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].strict_transport_security[0].include_subdomains
      && !aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].strict_transport_security[0].preload
      && aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].strict_transport_security[0].override
    )
    error_message = "HSTS debe ser max-age=31536000; includeSubDomains."
  }

  assert {
    condition     = aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].content_type_options[0].override
    error_message = "X-Content-Type-Options: nosniff debe aplicarse."
  }

  assert {
    condition = (
      aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].referrer_policy[0].referrer_policy == "strict-origin-when-cross-origin"
      && aws_cloudfront_response_headers_policy.web[0].security_headers_config[0].referrer_policy[0].override
    )
    error_message = "Referrer-Policy debe ser strict-origin-when-cross-origin."
  }

  assert {
    condition = {
      for i in aws_cloudfront_response_headers_policy.web[0].custom_headers_config[0].items : i.header => i.value if i.override
      } == {
      "Permissions-Policy"           = "camera=(), microphone=(), geolocation=(self)"
      "Cross-Origin-Opener-Policy"   = "same-origin"
      "Cross-Origin-Resource-Policy" = "same-origin"
    }
    error_message = "Permissions-Policy, COOP y CORP deben tener los valores de §2.6 y sobrescribir."
  }
}

run "no_policy_when_powered_off" {
  command = plan

  variables {
    power_on = false
  }

  assert {
    condition     = length(aws_cloudfront_response_headers_policy.web) == 0
    error_message = "Sin CDN no debe haber política de cabeceras."
  }
}
