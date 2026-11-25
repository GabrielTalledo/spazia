output "state_bucket_name" {
  description = "Nombre previsto del depósito del estado remoto."
  value       = local.state_bucket_name
}

output "role_arns" {
  description = "ARN de los tres roles de Spazia, para los perfiles de AWS y la CI."
  value = {
    read   = aws_iam_role.read.arn
    deploy = aws_iam_role.deploy.arn
    ci     = aws_iam_role.ci.arn
  }
}

output "boundary_policy_arn" {
  description = "Límite de permisos que todo rol de Spazia debe llevar."
  value       = aws_iam_policy.boundary.arn
}
