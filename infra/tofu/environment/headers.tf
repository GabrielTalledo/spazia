# Cabeceras de respuesta de la web en la CDN (SPEC-003 R35, §2.6; RNF-13). La CSP
# se lee del archivo único que también usa la construcción de la web, para que la
# web local y la CDN no diverjan; el hash del guion previo al pintado viene de ahí.

locals {
  csp_file = "${path.module}/../../../frontend/csp/content-security-policy.json"
  csp      = jsondecode(file(local.csp_file))

  # Las directivas son una lista ordenada: se serializan en el orden del archivo.
  content_security_policy = join("; ", [
    for d in local.csp.directives : join(" ", concat([d.name], d.sources))
  ])

  # Valores de §2.6 que la CDN aplica a la web; la API y /auth/* los recibe del núcleo.
  web_headers = {
    hsts_max_age_seconds   = 31536000
    referrer_policy        = "strict-origin-when-cross-origin"
    permissions_policy     = "camera=(), microphone=(), geolocation=(self)"
    cross_origin_opener    = "same-origin"
    cross_origin_resources = "same-origin"
  }

  # Identificador para enlazarlo en F1 solo al comportamiento por defecto de la
  # distribución (la web); los comportamientos de /api/* y /auth/* no lo usan.
  web_response_headers_policy_id = one(aws_cloudfront_response_headers_policy.web[*].id)
}

resource "aws_cloudfront_response_headers_policy" "web" {
  count = local.cdn_enabled ? 1 : 0

  name    = "${local.name_prefix}-web-headers"
  comment = "Cabeceras de seguridad de la web (SPEC-003 2.6)"

  security_headers_config {
    content_security_policy {
      content_security_policy = local.content_security_policy
      override                = true
    }

    strict_transport_security {
      access_control_max_age_sec = local.web_headers.hsts_max_age_seconds
      include_subdomains         = true
      preload                    = false
      override                   = true
    }

    content_type_options {
      override = true
    }

    referrer_policy {
      referrer_policy = local.web_headers.referrer_policy
      override        = true
    }
  }

  # CloudFront no tiene campos propios para estas tres; van como cabeceras propias.
  custom_headers_config {
    items {
      header   = "Permissions-Policy"
      value    = local.web_headers.permissions_policy
      override = true
    }

    items {
      header   = "Cross-Origin-Opener-Policy"
      value    = local.web_headers.cross_origin_opener
      override = true
    }

    items {
      header   = "Cross-Origin-Resource-Policy"
      value    = local.web_headers.cross_origin_resources
      override = true
    }
  }
}
