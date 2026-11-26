terraform {
  required_version = ">= 1.11.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    # Genera la cabecera secreta del origen (R7) y las contraseñas efímeras de los roles (R36).
    random = {
      source  = "hashicorp/random"
      version = "~> 3.7"
    }
  }
}
