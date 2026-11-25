# CDN de la ventana (SPEC-007 R20, R21, R24; D-13, DLT-003, X-15, SPEC-003 R35): una
# distribución con la web en S3 por control de acceso de origen y la API en el origen del
# núcleo (IP elástica), sin caché y con la cabecera secreta. Sin dominio propio (AA-04): el
# visitante entra por el certificado de la CDN y el origen sirve HTTP:80 solo a la CDN.
# cdn_pricing_mode es el modo contratado (pay_as_you_go por defecto); el proveedor no lo
# gestiona: solo se registra como etiqueta.

locals {
  # Políticas administradas de AWS (identificadores publicados).
  caching_optimized_id              = "658327ea-f89d-4fab-a63d-7e88639e58f6"
  caching_disabled_id               = "4135ea2d-6df8-44a3-9df3-4b5a84be39ad"
  all_viewer_and_cdn_headers_policy = "33f36d7e-f396-46d9-90e0-52428a34d9dc"
  web_origin_id                     = "web"
  core_origin_id                    = "core"
  all_methods                       = ["GET", "HEAD", "OPTIONS", "PUT", "POST", "PATCH", "DELETE"]
}

resource "aws_cloudfront_origin_access_control" "web" {
  count = local.cdn_enabled ? 1 : 0

  name                              = "${local.name_prefix}-web"
  description                       = "Acceso de la CDN al deposito de la web"
  origin_access_control_origin_type = "s3"
  signing_behavior                  = "always"
  signing_protocol                  = "sigv4"
}

resource "aws_cloudfront_distribution" "web" {
  count = local.cdn_enabled ? 1 : 0

  comment             = "${local.name_prefix} web y API"
  enabled             = true
  is_ipv6_enabled     = true
  default_root_object = "index.html"
  http_version        = "http2and3"
  price_class         = "PriceClass_100"
  web_acl_id          = local.waf_enabled ? aws_wafv2_web_acl.this[0].arn : null

  tags = { Name = local.names.cdn, pricing_mode = var.cdn_pricing_mode }

  origin {
    origin_id                = local.web_origin_id
    domain_name              = "${local.persistent.web_bucket}.s3.${var.region}.amazonaws.com"
    origin_access_control_id = aws_cloudfront_origin_access_control.web[0].id
  }

  origin {
    origin_id   = local.core_origin_id
    domain_name = aws_eip.core[0].public_dns

    custom_origin_config {
      http_port                = 80
      https_port               = 443
      origin_protocol_policy   = "http-only"
      origin_ssl_protocols     = ["TLSv1.2"]
      origin_read_timeout      = 60
      origin_keepalive_timeout = 60
    }

    custom_header {
      name  = "X-Origin-Verify"
      value = local.origin_verify_current
    }
  }

  # La web: la política de cabeceras y la CSP van solo aquí (R20, SPEC-003 R35).
  default_cache_behavior {
    target_origin_id           = local.web_origin_id
    viewer_protocol_policy     = "redirect-to-https"
    allowed_methods            = ["GET", "HEAD", "OPTIONS"]
    cached_methods             = ["GET", "HEAD"]
    compress                   = true
    cache_policy_id            = local.caching_optimized_id
    response_headers_policy_id = local.web_response_headers_policy_id
  }

  # La API, la sesión y el flujo en vivo: al núcleo, sin caché, con todo lo del visitante.
  dynamic "ordered_cache_behavior" {
    for_each = local.no_cache_paths
    content {
      path_pattern             = ordered_cache_behavior.value
      target_origin_id         = local.core_origin_id
      viewer_protocol_policy   = "redirect-to-https"
      allowed_methods          = local.all_methods
      cached_methods           = ["GET", "HEAD"]
      compress                 = false
      cache_policy_id          = local.caching_disabled_id
      origin_request_policy_id = local.all_viewer_and_cdn_headers_policy
    }
  }

  # El depósito devuelve 403 para rutas del cliente (router de la web): se sirve la página.
  custom_error_response {
    error_code            = 403
    response_code         = 200
    response_page_path    = "/index.html"
    error_caching_min_ttl = 0
  }

  restrictions {
    geo_restriction {
      restriction_type = "none"
    }
  }

  viewer_certificate {
    cloudfront_default_certificate = true
    minimum_protocol_version       = "TLSv1.2_2021"
  }
}
