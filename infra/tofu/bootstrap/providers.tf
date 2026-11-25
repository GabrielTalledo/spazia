# Región por variable (D-12). Las credenciales nunca se declaran aquí: la CI usa
# identidad federada y en local se usa el perfil del entorno.
provider "aws" {
  region = var.region

  default_tags {
    tags = local.common_tags
  }
}
