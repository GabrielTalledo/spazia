# Región por variable (D-12). Las credenciales nunca se declaran aquí: la CI usa
# identidad federada y en local se usa el perfil del entorno.
provider "aws" {
  region = var.region

  default_tags {
    tags = local.common_tags
  }
}

# El certificado de la CDN y la regla de filtrado existen solo en us-east-1
# (D-12), cualquiera sea la región del resto.
provider "aws" {
  alias  = "us_east_1"
  region = "us-east-1"

  default_tags {
    tags = local.common_tags
  }
}
