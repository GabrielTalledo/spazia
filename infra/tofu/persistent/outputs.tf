output "resource_names" {
  description = "Nombres previstos de los recursos persistentes."
  value       = local.names
}

output "parameter_names" {
  description = "Nombres de parámetros del entorno: los de la IaC y los que carga el tesista (solo nombres, nunca valores)."
  value = {
    managed          = local.parameters
    externally_added = local.externally_loaded_parameter_names
  }
}

output "ingest_queue_arn" {
  description = "ARN de la cola de ingesta que consume el núcleo."
  value       = aws_sqs_queue.ingest.arn
}

output "ingest_dlq_arn" {
  description = "ARN de la cola de fallidos."
  value       = aws_sqs_queue.ingest_dlq.arn
}

output "bucket_arns" {
  description = "ARN de los depósitos (web, artifacts, backups, photos, reports) para los roles del entorno."
  value       = { for k, b in aws_s3_bucket.this : k => b.arn }
}

output "core_repository_arn" {
  description = "ARN del repositorio de imágenes del núcleo."
  value       = aws_ecr_repository.core.arn
}

output "iot_thing_type_name" {
  description = "Tipo de cosa de los nodos (LOTE-F1-04 aprovisiona las cosas)."
  value       = aws_iot_thing_type.node.name
}

output "iot_policy_name" {
  description = "Política IoT común de los nodos."
  value       = aws_iot_policy.node.name
}

output "parameter_path" {
  description = "Ruta de parámetros del entorno; el rol del núcleo solo puede leer bajo ella."
  value       = local.parameter_path
}

output "iot_snapshot_viewer_policy_name" {
  description = "Política IoT del cliente efímero de la vista instantánea (ADR-0022)"
  value       = aws_iot_policy.snapshot_viewer.name
}

output "model_signing_public_key_parameter" {
  description = "Parámetro con la clave pública de firma de modelos; null mientras no exista el archivo"
  value       = try(aws_ssm_parameter.model_signing_public_key[0].name, null)
}

output "unsubscribe_hmac_prefix" {
  description = "Prefijo SSM de las claves HMAC de la baja en un clic; el valor nunca sale como salida"
  value       = local.unsubscribe_hmac_prefix
}

output "unsubscribe_hmac_active_kid" {
  description = "Kid activo de la baja en un clic; debe coincidir con mail_unsubscribe_active_kid del entorno"
  value       = element(var.unsubscribe_hmac_kids, length(var.unsubscribe_hmac_kids) - 1)
}
