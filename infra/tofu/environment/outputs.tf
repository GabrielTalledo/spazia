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
