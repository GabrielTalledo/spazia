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
  description = "Dominio de la plataforma. Lo define el tesista en AA-04 (F1); hasta entonces es null."
  type        = string
  default     = null
  nullable    = true
}

variable "budget_notification_emails" {
  description = "Correos de los avisos del presupuesto (R31). Datos personales: van en prod.secret.tfvars o en TF_VAR_budget_notification_emails, nunca en el repositorio."
  type        = list(string)
  default     = []
  sensitive   = true

  validation {
    condition     = alltrue([for e in var.budget_notification_emails : can(regex("^[^@[:space:]]+@[^@[:space:]]+[.][^@[:space:]]+$", e))])
    error_message = "Cada aviso del presupuesto debe ser un correo con forma nombre@dominio."
  }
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

variable "daily_dumps_kept_days" {
  description = "Días que se conservan los volcados lógicos diarios del prefijo daily/ (DLT-008)."
  type        = number
  default     = 7

  validation {
    condition     = var.daily_dumps_kept_days >= 2 && var.daily_dumps_kept_days <= 35
    error_message = "Los volcados diarios se conservan entre 2 y 35 días."
  }
}

variable "backup_offsite" {
  description = "Copia fuera de la cuenta (DAT-01): depósito de destino en otra cuenta, con versionado y con una política que permita la replicación. Null omite la copia y queda [NO VERIFICADO]."
  type = object({
    bucket_arn = string
    account_id = string
  })
  default = null

  validation {
    condition     = var.backup_offsite == null ? true : can(regex("^arn:aws:s3:::[a-z0-9.-]{3,63}$", var.backup_offsite.bucket_arn)) && can(regex("^[0-9]{12}$", var.backup_offsite.account_id))
    error_message = "backup_offsite exige el ARN de un depósito S3 y un identificador de cuenta de 12 dígitos."
  }
}

variable "alarm_dlq_messages_min" {
  description = "Mensajes visibles en la cola de fallidos desde los que se alarma (DLT-020, D-05): 1 = «no vacía»."
  type        = number
  default     = 1

  validation {
    condition     = var.alarm_dlq_messages_min >= 1
    error_message = "El umbral de la cola de fallidos debe ser al menos 1."
  }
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
  description = "Activa solo la alarma de «sonda no sana». La sonda siempre existe y, con el entorno apagado, solo emite latido (SPEC-007 R10, INV-16)."
  type        = bool
  default     = true
}

variable "alarm_queue_oldest_age_seconds" {
  description = "Edad máxima del mensaje más antiguo de la cola de ingesta antes de avisar (DLT-020, SPEC-007 R11)."
  type        = number
  default     = 300
}

variable "max_window_hours" {
  description = "Horas de encendido del entorno tras las cuales se avisa al tesista (SPEC-007 R27, INV-15)."
  type        = number
  default     = 12
}
variable "probe_interval_minutes" {
  description = "Intervalo de la sonda sintética en minutos (06 §10, D-19: cada minuto)."
  type        = number
  default     = 1
}

variable "adopt_account_budget" {
  description = "Adopta por import el presupuesto creado en AA-01 (DLT-020). Solo las pruebas con proveedor simulado lo desactivan: tofu test no admite import."
  type        = bool
  default     = true
}

variable "db_role_password_version" {
  description = "Versión de las contraseñas de spazia_owner y spazia_app (SPEC-007 R36). Subirla regenera y reescribe ambas; luego se abre una ventana con db_bootstrap = always para fijarlas en la base."
  type        = number
  default     = 1

  validation {
    condition     = var.db_role_password_version >= 1 && floor(var.db_role_password_version) == var.db_role_password_version
    error_message = "db_role_password_version debe ser un entero positivo."
  }
}

variable "photo_upload_origins" {
  description = "Orígenes web que pueden subir fotos con URL prefirmada (CORS del depósito de fotos, ADR-0013). Con la CDN estable (ADR-0010) basta su dominio; vacío omite el CORS."
  type        = list(string)
  default     = []

  validation {
    condition     = alltrue([for o in var.photo_upload_origins : can(regex("^https://[a-z0-9.-]+$", o))])
    error_message = "Cada origen de subida debe ser https://<dominio> sin ruta."
  }
}

variable "photo_incoming_expire_days" {
  description = "Días tras los que caducan los originales sin procesar del prefijo incoming/ (ADR-0013); una subida vencida o abandonada no debe conservar bytes ni metadatos EXIF."
  type        = number
  default     = 1

  validation {
    condition     = var.photo_incoming_expire_days >= 1 && var.photo_incoming_expire_days <= 7
    error_message = "La caducidad de incoming/ debe estar entre 1 y 7 días."
  }
}

variable "identity_key_version" {
  description = "Versión de las claves de identidad (TOTP y cookie de ingreso). Subirla las regenera y reescribe; invalida los TOTP inscritos."
  type        = number
  default     = 1

  validation {
    condition     = var.identity_key_version >= 1 && floor(var.identity_key_version) == var.identity_key_version
    error_message = "identity_key_version debe ser un entero positivo."
  }
}

variable "unsubscribe_hmac_kids" {
  description = "Identificadores de las claves HMAC de la baja en un clic (ADR-0020); el último es el activo. Agregar uno rota la clave sin invalidar los enlaces firmados con los anteriores."
  type        = list(string)
  default     = ["k1"]

  validation {
    condition     = length(var.unsubscribe_hmac_kids) >= 1 && alltrue([for k in var.unsubscribe_hmac_kids : can(regex("^[a-z0-9-]{1,32}$", k))])
    error_message = "unsubscribe_hmac_kids necesita al menos un kid de 1 a 32 caracteres [a-z0-9-]."
  }
}
