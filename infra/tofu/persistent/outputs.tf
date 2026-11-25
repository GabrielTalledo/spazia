output "resource_names" {
  description = "Nombres previstos de los recursos persistentes."
  value       = local.names
}

output "parameter_path" {
  description = "Ruta de parámetros del entorno; el rol del núcleo solo puede leer bajo ella."
  value       = local.parameter_path
}
