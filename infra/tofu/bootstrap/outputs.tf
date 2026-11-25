output "state_bucket_name" {
  description = "Depósito del estado remoto; se pasa a los tres conjuntos con -backend-config."
  value       = aws_s3_bucket.state.bucket
}

output "state_bucket_arn" {
  description = "ARN del depósito del estado remoto, para el límite de permisos y el rol de plan."
  value       = local.state_bucket_arn
}

output "role_arns" {
  description = "ARN de los cuatro roles de Spazia, para los perfiles de AWS y la CI."
  value = {
    read    = aws_iam_role.read.arn
    deploy  = aws_iam_role.deploy.arn
    ci      = aws_iam_role.ci.arn
    ci_plan = aws_iam_role.ci_plan.arn
  }
}

output "boundary_policy_arn" {
  description = "Límite de permisos que todo rol de Spazia debe llevar."
  value       = aws_iam_policy.boundary.arn
}
