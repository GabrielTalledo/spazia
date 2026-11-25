# Configuración parcial: depósito, clave y región se pasan con -backend-config
# en la CI. Nunca se escriben valores de la cuenta en el repositorio.
terraform {
  backend "s3" {}
}
