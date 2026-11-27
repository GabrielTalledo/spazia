output "resource_names" {
  description = "Nombres previstos de los recursos del entorno."
  value       = local.names
}

output "power_state" {
  description = "Resumen del encendido por fases y del perfil de base."
  value = {
    power_on        = var.power_on
    compute_count   = local.compute_count
    rds_enabled     = local.rds_enabled
    db_in_container = local.db_in_container
    db_multi_az     = var.db_multi_az
    cdn_enabled     = local.cdn_enabled
    waf_enabled     = local.waf_enabled
  }
}

output "subnets" {
  description = "Bloques previstos de las subredes públicas y privadas."
  value = {
    public  = local.public_subnet_cidrs
    private = local.private_subnet_cidrs
  }
}

output "waf_rules" {
  description = "Reglas de filtrado previstas con su prioridad y límite."
  value       = local.waf_rules
}

output "photos_wiring" {
  description = "Lo que el núcleo necesita para las fotos (ADR-0013). Sin secretos: llega a la instancia como SPAZIA_PHOTOS_* (spazia.photos.*) en core.env."
  value = {
    enabled               = local.photos_enabled
    bucket                = local.persistent.buckets.photos
    key_pair_id           = local.photos_enabled ? aws_cloudfront_public_key.photos[0].id : null
    private_key_parameter = local.photos_private_key_param
  }
}

output "db_wiring" {
  description = "Conexión de la base y modo bootstrap (R34, R38, R39). Sin secretos: ubicación, modo y ARN del secreto."
  value = {
    host                 = local.rds_enabled ? aws_db_instance.this[0].address : null
    port                 = local.rds_enabled ? aws_db_instance.this[0].port : null
    bootstrap_active     = local.db_bootstrap_active
    master_secret_arn    = local.db_master_secret_arn
    ca_bundle_url        = local.rds_ca_bundle_url
    parameter_group_name = local.rds_enabled ? aws_db_parameter_group.this[0].name : null
  }
}
