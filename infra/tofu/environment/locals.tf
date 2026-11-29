locals {
  project     = "tesis-spazia"
  name_prefix = "${local.project}-${var.environment}"

  common_tags = {
    project = local.project
    env     = var.environment
  }

  protected_tags = merge(local.common_tags, { "spazia:protected" = "true" })

  # Encendido por fases (D-14) y perfiles P1, P2 y P3.
  compute_count   = var.power_on ? var.asg_size : 0
  rds_enabled     = var.power_on && var.db_mode == "rds"
  db_in_container = var.power_on && var.db_mode == "container"
  core_on         = var.power_on
  cdn_enabled     = var.power_on || var.cdn_persistent
  photos_enabled  = local.cdn_enabled && var.photo_signing_public_key_pem != null
  # Lo crea scripts/photo-signing-key.sh fuera de la IaC (ADR-0013): el estado no guarda la privada.
  photos_private_key_param = "/${local.project}/${var.environment}/photos/signing-private-key"
  waf_enabled              = var.power_on && var.waf_enabled
  db_skip_final_snap       = !var.db_final_snapshot
  db_restore_from_pit      = var.db_restore_time != null

  # Red: subredes /20 derivadas del bloque; públicas primero, privadas después.
  public_subnet_cidrs  = [for i in range(var.az_count) : cidrsubnet(var.vpc_cidr, 4, i)]
  private_subnet_cidrs = [for i in range(var.az_count) : cidrsubnet(var.vpc_cidr, 4, i + 8)]

  names = {
    vpc            = "${local.name_prefix}-vpc"
    core_sg        = "${local.name_prefix}-core-sg"
    core_http_sg   = "${local.name_prefix}-core-http-sg"
    db_sg          = "${local.name_prefix}-db-sg"
    core_asg       = "${local.name_prefix}-core"
    core_role      = "${local.name_prefix}-core-role"
    db             = "${local.name_prefix}-db"
    db_subnets     = "${local.name_prefix}-db-subnets"
    cdn            = "${local.name_prefix}-cdn"
    waf            = "${local.name_prefix}-waf"
    final_snapshot = "${local.name_prefix}-db-final"
    eip            = "${local.name_prefix}-core-eip"
    core_template  = "${local.name_prefix}-core"
    state_param    = "/${local.project}/${var.environment}/environment/state"
    cpu_alarm      = "${local.name_prefix}-cpu-credit-balance"
    db_params      = "${local.name_prefix}-db-pg18-"
  }

  # Modo bootstrap de la base (SPEC-007 R38, ADR-0009): activo solo si hay base en RDS y, con
  # auto, solo cuando es nueva (sin instantánea ni punto en el tiempo). Habilita al rol del
  # núcleo a leer el secreto del administrador y a la unidad de arranque a aplicar bootstrap.sql.
  db_bootstrap_active = local.rds_enabled && (var.db_bootstrap == "always" || (var.db_bootstrap == "auto" && !local.restoring && !local.has_pit_time))

  # Secreto administrado por RDS del usuario administrador; vacío si el modo no está activo.
  db_master_secret_arn = local.db_bootstrap_active ? try(aws_db_instance.this[0].master_user_secret[0].secret_arn, "") : ""

  # Paquete de CA regional de RDS (documentación oficial de RDS, TLS) y bootstrap.sql incrustado.
  rds_ca_bundle_url = "https://truststore.pki.rds.amazonaws.com/${var.region}/${var.region}-bundle.pem"

  # Reglas de filtrado previstas (D-13): cinco reglas.
  waf_rules = [
    { name = "common-protections", priority = 10, limit = null },
    { name = "known-bad-inputs", priority = 20, limit = null },
    { name = "rate-general", priority = 30, limit = var.waf_rate_limit_general },
    { name = "rate-strict-auth-public", priority = 40, limit = var.waf_rate_limit_strict },
    { name = "reserve", priority = 50, limit = null },
  ]

  # Rutas que la CDN nunca guarda en caché (D-13, INV-14, PV-07 (j)). El flujo
  # en vivo es /api/v1/stream (CFL-023); se lista aparte aunque /api/* lo cubre.
  # /sensorthings/* es la fachada de solo lectura del núcleo (ADR-0026, FE-89).
  no_cache_paths = ["/api/*", "/auth/*", "/api/v1/stream", "/sensorthings/*"]

  # Rutas de la regla estricta de tasa (D-13): ingreso en la raíz, sesión y
  # segundo factor bajo la API, y API pública con su fachada SensorThings.
  # Los datos abiertos (ADR-0029) quedan bajo /api/public/*: 300 en 5 min = 60 por minuto.
  waf_strict_paths = ["/auth/*", "/api/v1/auth/*", "/api/public/*", "/sensorthings/*"]
}

check "power_on_profiles" {
  assert {
    condition     = !(var.db_multi_az && var.db_mode == "container")
    error_message = "db_multi_az (P3) solo aplica con db_mode = rds."
  }

  assert {
    condition     = !(var.db_restore_time != null && var.db_restore_snapshot_identifier != null)
    error_message = "Use db_restore_time o db_restore_snapshot_identifier, no ambos."
  }

  assert {
    condition     = var.environment == "test" || var.db_final_snapshot
    error_message = "En prod la base siempre toma instantánea final antes de destruirse (INV-13)."
  }
}

check "mail_requires_sender" {
  assert {
    condition     = var.mail_provider == "none" || var.mail_from != ""
    error_message = "Con un proveedor de correo real, mail_from es obligatorio (AA-06)."
  }
}
