variable "region" {
  description = "Región principal (D-12). Ningún nombre de recurso la incluye."
  type        = string
  default     = "us-east-1"

  validation {
    condition     = can(regex("^[a-z]{2}-[a-z]+-[0-9]$", var.region))
    error_message = "La región debe tener la forma de un código de región (por ejemplo, us-east-1)."
  }
}

variable "environment" {
  description = "Entorno desplegable (06 §10, SD-13): prod continuo o test efímero."
  type        = string

  validation {
    condition     = contains(["prod", "test"], var.environment)
    error_message = "El entorno debe ser prod o test."
  }
}

variable "domain_name" {
  description = "Dominio de la plataforma. Lo define el tesista; no tiene valor por defecto."
  type        = string
}

variable "queue_retention_days" {
  description = "Retención de la cola de ingreso y de la cola de fallidos (SD-07, PD-12)."
  type        = number
  default     = 14

  validation {
    condition     = var.queue_retention_days >= 1 && var.queue_retention_days <= 14
    error_message = "La retención de la cola debe estar entre 1 y 14 días."
  }
}

variable "queue_max_receive_count" {
  description = "Recepciones de un mensaje antes de enviarlo a la cola de fallidos."
  type        = number
  default     = 5
}

variable "weekly_dumps_kept" {
  description = "Volcados lógicos semanales conservados en el depósito de respaldos (D-04 (e))."
  type        = number
  default     = 4
}

variable "image_versions_kept" {
  description = "Imágenes conservadas por repositorio; incluye siempre la vigente y la anterior para la reversión (INV-12)."
  type        = number
  default     = 10

  validation {
    condition     = var.image_versions_kept >= 2
    error_message = "Se deben conservar al menos dos imágenes para poder revertir."
  }
}

variable "probe_enabled" {
  description = "Sonda sintética externa (D-16). Se desactiva mientras el entorno está apagado para no alarmar."
  type        = bool
  default     = true
}

variable "probe_interval_minutes" {
  description = "Intervalo de la sonda sintética."
  type        = number
  default     = 5
}
