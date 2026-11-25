# Estado remoto parcial (SPEC-003 R36): bloqueo nativo, sin DynamoDB. Depósito,
# región y clave (environment/<env>/terraform.tfstate) se pasan con -backend-config;
# nunca se escriben valores de la cuenta en el repositorio.
terraform {
  backend "s3" {
    encrypt      = true
    use_lockfile = true
  }
}
