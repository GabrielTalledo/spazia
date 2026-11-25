variable "region" {
  description = "Región principal (D-12). Ningún nombre de recurso la incluye."
  type        = string
  default     = "us-east-1"

  validation {
    condition     = can(regex("^[a-z]{2}-[a-z]+-[0-9]$", var.region))
    error_message = "La región debe tener la forma de un código de región (por ejemplo, us-east-1)."
  }
}

variable "state_bucket_suffix" {
  description = "Sufijo aleatorio para que el nombre del depósito del estado sea único sin incluir datos de la cuenta."
  type        = string

  validation {
    condition     = can(regex("^[a-z0-9]{6,12}$", var.state_bucket_suffix))
    error_message = "El sufijo debe tener de 6 a 12 caracteres en minúsculas o dígitos."
  }
}

variable "ci_repository" {
  description = "Repositorio autorizado a asumir el rol de la CI por identidad federada (propietario/nombre)."
  type        = string

  validation {
    condition     = can(regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$", var.ci_repository))
    error_message = "Use la forma propietario/nombre."
  }
}

variable "ci_allowed_refs" {
  description = "Ramas o entornos de la CI que pueden asumir el rol de despliegue."
  type        = list(string)
  default     = ["refs/heads/main"]
}

variable "operator_user_name" {
  description = "Usuario IAM del tesista que puede asumir los roles de lectura y despliegue."
  type        = string
  default     = "spazia-tesista"
}
