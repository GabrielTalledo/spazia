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

variable "ci_repository_owner_id" {
  description = "Identificador numérico del propietario del repositorio (público: gh api repos/<repo> --jq .owner.id); va en variables del repositorio, no en el código."
  type        = string

  validation {
    condition     = can(regex("^[0-9]+$", var.ci_repository_owner_id))
    error_message = "El identificador del propietario debe ser numérico."
  }
}

variable "ci_repository_id" {
  description = "Identificador numérico del repositorio (público: gh api repos/<repo> --jq .id)."
  type        = string

  validation {
    condition     = can(regex("^[0-9]+$", var.ci_repository_id))
    error_message = "El identificador del repositorio debe ser numérico."
  }
}

variable "ci_plan_subjects" {
  description = "Sufijos de sub que pueden asumir el rol de plan: los PR y la rama principal (deriva diaria)."
  type        = list(string)
  default     = ["pull_request", "ref:refs/heads/main"]

  validation {
    condition     = alltrue([for s in var.ci_plan_subjects : can(regex("^(pull_request|ref:refs/heads/[A-Za-z0-9._/-]+)$", s))])
    error_message = "Cada sufijo debe ser pull_request o ref:refs/heads/<rama>; sin comodines."
  }
}
