terraform {
  required_version = ">= 1.10.0"

  required_providers {
    aws = {
      source  = "hashicorp/aws"
      version = "~> 6.0"
    }
    # Genera los dos valores de la cabecera secreta del origen (SPEC-007 R7).
    random = {
      source  = "hashicorp/random"
      version = "~> 3.7"
    }
  }
}
