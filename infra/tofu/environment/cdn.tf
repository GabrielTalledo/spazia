# CDN (SPEC-007 R20, R21, R24; D-13, DLT-003, X-15, SPEC-003 R35; ADR-0010, ADR-0013): una
# distribución con la web en S3 por control de acceso de origen y la API en el origen del
# núcleo (IP elástica), sin caché y con la cabecera secreta. Sin dominio propio (AA-04): el
# visitante entra por el certificado de la CDN y el origen sirve HTTP:80 solo a la CDN.
# Con cdn_persistent la distribución no se retira con el entorno (dominio estable): sin núcleo,
# /api/* y /auth/* responden 503 desde una función de la CDN. El WAF sigue atado a power_on.
# cdn_pricing_mode es el modo contratado (pay_as_you_go por defecto); el proveedor no lo
# gestiona: solo se registra como etiqueta.

locals {
  # Políticas administradas de AWS (identificadores publicados).
  caching_optimized_id              = "658327ea-f89d-4fab-a63d-7e88639e58f6"
  caching_disabled_id               = "4135ea2d-6df8-44a3-9df3-4b5a84be39ad"
  all_viewer_and_cdn_headers_policy = "33f36d7e-f396-46d9-90e0-52428a34d9dc"
  web_origin_id                     = "web"
  core_origin_id                    = "core"
  photos_origin_id                  = "photos"
  all_methods                       = ["GET", "HEAD", "OPTIONS", "PUT", "POST", "PATCH", "DELETE"]

  # Con el núcleo apagado las rutas del núcleo se atienden en el borde (503) y el origen
  # vigente es la web, que existe siempre.
  api_origin_id = local.core_on ? local.core_origin_id : local.web_origin_id
}

resource "aws_cloudfront_origin_access_control" "web" {
  count = local.cdn_enabled ? 1 : 0

  name                              = "${local.name_prefix}-web"
  description                       = "Acceso de la CDN a los depositos de la web y de las fotos"
  origin_access_control_origin_type = "s3"
  signing_behavior                  = "always"
  signing_protocol                  = "sigv4"
}

# Fuera de servicio (ADR-0010): una API recibe application/problem+json (RFC 9457) y el
# visitante una página breve. Retry-After orienta a los clientes; nada se guarda en caché.
# Existe mientras exista la CDN; power_on solo cambia su asociación en la distribución. Con
# count atado a power_on, la apertura la borraba antes de desasociarla (409 FunctionInUse).
resource "aws_cloudfront_function" "out_of_service" {
  count = local.cdn_enabled ? 1 : 0

  name    = "${local.name_prefix}-out-of-service"
  runtime = "cloudfront-js-2.0"
  comment = "503 de las rutas del nucleo con el nucleo apagado (ADR-0010)"
  publish = true
  code    = file("${path.module}/functions/out-of-service.js")
}

# Respaldo de la web de página única solo para el origen S3 (ADR-0010): sustituye al antiguo
# custom_error_response global, que convertía los 401/403/404 de la API en index.html 200.
resource "aws_cloudfront_function" "spa_fallback" {
  count = local.cdn_enabled ? 1 : 0

  name    = "${local.name_prefix}-spa-fallback"
  runtime = "cloudfront-js-2.0"
  comment = "Rutas del cliente a /index.html solo en el origen de la web"
  publish = true
  code    = file("${path.module}/functions/spa-fallback.js")
}

# Claves de las URL firmadas de /media/* (ADR-0013). Solo la pública entra a la IaC.
resource "aws_cloudfront_public_key" "photos" {
  count = local.photos_enabled ? 1 : 0

  # El nombre lleva la huella de la clave: rotarla crea la nueva antes de borrar la anterior,
  # porque el grupo de claves aún referencia la vieja y CloudFront no deja borrarla en uso.
  name    = "${local.name_prefix}-photos-${substr(sha256(trimspace(replace(var.photo_signing_public_key_pem, "\r", ""))), 0, 8)}"
  comment = "Valida las URL firmadas de las fotos (ADR-0013)"
  # Se normaliza (sin CR, con salto final) porque el parámetro puede venir con CRLF si se publicó desde Windows.
  encoded_key = "${trimspace(replace(var.photo_signing_public_key_pem, "\r", ""))}\n"

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_cloudfront_key_group" "photos" {
  count = local.photos_enabled ? 1 : 0

  name    = "${local.name_prefix}-photos"
  comment = "Firmantes autorizados de las fotos (ADR-0013)"
  items   = [aws_cloudfront_public_key.photos[0].id]
}

resource "aws_cloudfront_distribution" "web" {
  depends_on = [aws_cloudfront_function.spa_fallback, aws_cloudfront_function.out_of_service]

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

  dynamic "origin" {
    for_each = local.core_on ? [1] : []
    content {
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
  }

  dynamic "origin" {
    for_each = local.photos_enabled ? [1] : []
    content {
      origin_id                = local.photos_origin_id
      domain_name              = "${local.persistent.buckets.photos}.s3.${var.region}.amazonaws.com"
      origin_access_control_id = aws_cloudfront_origin_access_control.web[0].id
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

    function_association {
      event_type   = "viewer-request"
      function_arn = "arn:${local.partition}:cloudfront::${local.account_id}:function/${local.name_prefix}-spa-fallback"
    }
  }

  # La API, la sesión y el flujo en vivo: al núcleo, sin caché, con todo lo del visitante.
  dynamic "ordered_cache_behavior" {
    for_each = local.no_cache_paths
    content {
      path_pattern             = ordered_cache_behavior.value
      target_origin_id         = local.api_origin_id
      viewer_protocol_policy   = "redirect-to-https"
      allowed_methods          = local.all_methods
      cached_methods           = ["GET", "HEAD"]
      compress                 = false
      cache_policy_id          = local.caching_disabled_id
      origin_request_policy_id = local.all_viewer_and_cdn_headers_policy

      dynamic "function_association" {
        for_each = local.core_on ? [] : [1]
        content {
          event_type   = "viewer-request"
          function_arn = aws_cloudfront_function.out_of_service[0].arn
        }
      }
    }
  }

  # Fotos procesadas (ADR-0013): solo con URL firmada. Los parámetros de la firma no entran
  # en la clave de caché de la política administrada, así que el objeto se comparte.
  dynamic "ordered_cache_behavior" {
    for_each = local.photos_enabled ? [1] : []
    content {
      path_pattern           = "/media/*"
      target_origin_id       = local.photos_origin_id
      viewer_protocol_policy = "https-only"
      allowed_methods        = ["GET", "HEAD"]
      cached_methods         = ["GET", "HEAD"]
      compress               = false
      cache_policy_id        = local.caching_optimized_id
      trusted_key_groups     = [aws_cloudfront_key_group.photos[0].id]
    }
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

  # DLT-043: con el certificado por defecto de *.cloudfront.net, CloudFront fija TLSv1 y el plan
  # mostraría deriva perpetua. Se retira en el mismo cambio que fije el certificado ACM de AA-04.
  lifecycle {
    ignore_changes = [viewer_certificate[0].minimum_protocol_version]
  }
}
