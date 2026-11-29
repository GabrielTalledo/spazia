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

# Encendido por fases (D-14): apagar es destruir el conjunto efímero y recrearlo.
variable "power_on" {
  description = "Enciende cómputo, base y CDN del entorno. false = ventana cerrada: solo queda la red y el conjunto persistent. Por defecto apagado: un apply olvidado no enciende costo (ADR-0006)."
  type        = bool
  default     = false
}

variable "db_mode" {
  description = "rds = perfil P2 (base administrada en una zona); container = contingencia P1 (base en contenedor en la instancia)."
  type        = string
  default     = "rds"

  validation {
    condition     = contains(["rds", "container"], var.db_mode)
    error_message = "db_mode debe ser rds o container."
  }
}

variable "db_multi_az" {
  description = "Perfil P3: base en dos zonas para la operación sostenida (D-14)."
  type        = bool
  default     = false
}

variable "db_engine_version" {
  description = "Versión mayor de PostgreSQL (D-04)."
  type        = string
  default     = "18"
}

variable "db_instance_class" {
  description = "Clase de la base administrada."
  type        = string
  default     = "db.t4g.micro"
}

variable "db_allocated_storage_gb" {
  description = "Almacenamiento inicial de la base."
  type        = number
  default     = 20
}

variable "db_backup_retention_days" {
  description = "Días de recuperación a un punto en el tiempo (D-04 (e); RNF-08: RPO de 5 min o menos)."
  type        = number
  default     = 7

  validation {
    condition     = var.db_backup_retention_days >= 1 && var.db_backup_retention_days <= 35
    error_message = "La retención de respaldos debe estar entre 1 y 35 días."
  }
}

variable "db_final_snapshot" {
  description = "Toma una instantánea final antes de destruir la base al apagar (D-14, INV-13). Solo se desactiva en test."
  type        = bool
  default     = true
}

variable "db_bootstrap" {
  description = "Modo bootstrap de la base (SPEC-007 R38): auto = solo si la base es nueva; always = fuerza (alta de la base o rotación de contraseñas); never = nunca y retira el permiso sobre el secreto del administrador."
  type        = string
  default     = "auto"

  validation {
    condition     = contains(["auto", "always", "never"], var.db_bootstrap)
    error_message = "db_bootstrap debe ser auto, always o never."
  }
}

variable "db_restore_snapshot_identifier" {
  description = "Instantánea desde la que se recrea la base al encender o restaurar (RNF-08). null = base nueva o PITR."
  type        = string
  default     = null
}

variable "db_restore_time" {
  description = "Instante RFC 3339 para restaurar a un punto en el tiempo (CP-30). null = sin restauración."
  type        = string
  default     = null
}

variable "instance_type" {
  description = "Tipo de la instancia del núcleo (D-03, D-14)."
  type        = string
  default     = "t4g.small"
}

variable "cpu_credits" {
  description = "Modo de créditos de CPU; standard evita cargos por ráfaga (D-14)."
  type        = string
  default     = "standard"

  validation {
    condition     = contains(["standard", "unlimited"], var.cpu_credits)
    error_message = "cpu_credits debe ser standard o unlimited."
  }
}

variable "asg_size" {
  description = "Tamaño fijo del grupo de autoescalado (mínimo = máximo, sin balanceador, D-03)."
  type        = number
  default     = 1
}

# Red (D-13).
variable "vpc_cidr" {
  description = "Bloque de direcciones de la red privada virtual."
  type        = string
  default     = "10.40.0.0/16"

  validation {
    condition     = can(cidrnetmask(var.vpc_cidr))
    error_message = "vpc_cidr debe ser un bloque CIDR IPv4 válido."
  }
}

variable "az_count" {
  description = "Zonas de disponibilidad: una subred pública y una privada en cada una."
  type        = number
  default     = 2

  validation {
    condition     = var.az_count == 2
    error_message = "D-13 fija dos zonas (requisito del grupo de subredes de la base)."
  }
}

variable "origin_dns_ttl" {
  description = "TTL en segundos del registro del origen (D-13)."
  type        = number
  default     = 60
}

# CDN y filtrado (D-13, DLT-003).
variable "cdn_pricing_mode" {
  description = "Modo de precio de la CDN: pay_as_you_go por defecto (DLT-003); flat queda permitido."
  type        = string
  default     = "pay_as_you_go"

  validation {
    condition     = contains(["pay_as_you_go", "flat"], var.cdn_pricing_mode)
    error_message = "cdn_pricing_mode debe ser pay_as_you_go o flat."
  }
}

variable "waf_enabled" {
  description = "Activa la regla de filtrado en la CDN (D-13). Con la opción B de DLT-003 se mantiene solo si el presupuesto lo admite: +10,13 USD/mes con pago por uso [CALCULADO]. Por defecto apagado: activarlo requiere el «sí» del tesista (SPEC-007 R22)."
  type        = bool
  default     = false
}

variable "waf_rate_limit_general" {
  description = "Peticiones por IP en 5 min antes del bloqueo general (D-13)."
  type        = number
  default     = 2000

  validation {
    condition     = var.waf_rate_limit_general >= 100
    error_message = "El límite general debe ser al menos 100."
  }
}

variable "waf_rate_limit_strict" {
  description = "Peticiones por IP en 5 min en /auth/* y /api/public/* (D-13)."
  type        = number
  default     = 300

  validation {
    condition     = var.waf_rate_limit_strict >= 100
    error_message = "El límite estricto debe ser al menos 100."
  }
}

# Alarmas (DLT-020). Los umbrales se miden en PV-03 y PV-06 y no se inventan.
variable "alarm_queue_oldest_age_seconds" {
  description = "Edad del mensaje más antiguo de la cola de ingreso que dispara la alarma. 300 s = señal de «retraso sostenido de más de 5 min» de la secuencia de escalado de D-14 (orden 6); se ajusta con PV-03 (DLT-020)."
  type        = number
  default     = 300
}

variable "alarm_cpu_credit_balance_min" {
  description = "Saldo mínimo de créditos de CPU antes de alarmar. Los maestros no fijan la cifra: sin cifra hasta medirla en PV-03 y PV-06 (DLT-020). Con null no se crea la alarma."
  type        = number
  default     = null
}

variable "max_window_hours" {
  description = "Horas de encendido tras las que persistent avisa al tesista (SPEC-007 R27); aquí solo se publica en el parámetro de estado."
  type        = number
  default     = 12
}

variable "db_final_snapshot_stamp" {
  description = "Sello AAAAMMDDhhmm del identificador de la instantánea final (spazia-<env>-final-<sello>, SPEC-007 H8). Se aplica con power_on aún en true, justo antes de cerrar la ventana: la destrucción usa el valor guardado en el estado."
  type        = string
  default     = null

  validation {
    condition     = var.db_final_snapshot_stamp == null || can(regex("^[0-9]{12}$", coalesce(var.db_final_snapshot_stamp, "x")))
    error_message = "El sello debe tener 12 dígitos AAAAMMDDhhmm."
  }
}

variable "db_restore_source_automated_backups_arn" {
  description = "ARN de los respaldos automáticos conservados de la base retirada, para restaurar a un punto en el tiempo con db_restore_time (SPEC-007 R19)."
  type        = string
  default     = null
}

variable "log_retention_days" {
  description = "Retención de los registros del contenedor del núcleo (03 §9: observabilidad de bajo costo)."
  type        = number
  default     = 7
}

# CDN estable (ADR-0010, DPR-014): con true la distribución sobrevive al apagado del entorno
# y /api/* y /auth/* responden 503 desde la propia CDN. Por defecto false para que el entorno
# efímero de ensayo (test, CP-32) no deje nada encendido; prod lo declara true.
variable "cdn_persistent" {
  description = "Mantiene la CDN con power_on=false (dominio y redirect_uri estables, ADR-0010). El filtrado WAF sigue atado a power_on."
  type        = bool
  default     = false
}

variable "photo_signing_public_key_pem" {
  description = "Clave pública (PEM) con la que la CDN valida las URL firmadas de /media/* (ADR-0013). La privada se genera fuera de la IaC y vive cifrada en Parameter Store, así el estado no guarda secretos. Null omite el comportamiento /media/*."
  type        = string
  default     = null
  nullable    = true

  validation {
    condition     = var.photo_signing_public_key_pem == null || can(regex("^-----BEGIN PUBLIC KEY-----", var.photo_signing_public_key_pem))
    error_message = "La clave pública debe estar en PEM (-----BEGIN PUBLIC KEY-----)."
  }
}

variable "mail_provider" {
  description = "Proveedor de correo de las notificaciones (D-17, AA-06): none = doble en memoria y todo va a la plataforma; resend = envío real con la clave de /tesis-spazia/<entorno>/notification/email-api-key."
  type        = string
  default     = "none"

  validation {
    condition     = contains(["none", "resend"], var.mail_provider)
    error_message = "mail_provider admite none o resend."
  }
}

variable "mail_from" {
  description = "Remitente verificado del correo (AA-06). Obligatorio con mail_provider distinto de none."
  type        = string
  default     = ""

  validation {
    condition     = var.mail_from == "" || can(regex("^[A-Za-z0-9._%+ <>@-]{3,120}$", var.mail_from))
    error_message = "mail_from debe ser una dirección de correo, con nombre opcional."
  }
}

variable "mail_daily_budget" {
  description = "Tope diario de correos del plan gratuito (DAT-02): 80 según 03; 200 según DAT-02 si el tesista lo confirma."
  type        = number
  default     = 80

  validation {
    condition     = var.mail_daily_budget >= 1 && var.mail_daily_budget <= 200
    error_message = "El tope diario de correos debe estar entre 1 y 200."
  }
}

variable "mail_unsubscribe_active_kid" {
  description = "Kid activo de las claves HMAC de la baja en un clic (ADR-0020); debe ser el último de unsubscribe_hmac_kids de persistent."
  type        = string
  default     = "k1"

  validation {
    condition     = can(regex("^[a-z0-9-]{1,32}$", var.mail_unsubscribe_active_kid))
    error_message = "mail_unsubscribe_active_kid admite de 1 a 32 caracteres [a-z0-9-]."
  }
}

variable "backup_enabled" {
  description = "Volcado lógico programado de la base mientras el núcleo está encendido (DLT-008)."
  type        = bool
  default     = true
}

variable "backup_schedule" {
  description = "Programación del volcado diario en UTC (expresión cron de SSM); por defecto 08:00 UTC = 03:00 en Lima, fuera del horario activo."
  type        = string
  default     = "cron(0 8 * * ? *)"
}

variable "backup_pg_image" {
  description = "Imagen con pg_dump y pg_restore de la versión del servidor (18). Espejo de las imágenes oficiales en ECR Público [NO VERIFICADO: fijar el resumen tras el primer volcado]."
  type        = string
  default     = "public.ecr.aws/docker/library/postgres:18-alpine"
}

variable "backup_offsite_enabled" {
  description = "Indica al núcleo que persistent replica los respaldos fuera de la cuenta (backup_offsite, DAT-01); con false la vista muestra la copia externa como ausente."
  type        = bool
  default     = false
}

variable "uvi_source" {
  description = "Fuente del pronóstico del IUV (FE-49): fallback = respaldo rotulado de Open-Meteo; senamhi = oficial, que sin uvi_url no aporta serie; none = sin fuente."
  type        = string
  default     = "fallback"

  validation {
    condition     = contains(["fallback", "senamhi", "none"], var.uvi_source)
    error_message = "uvi_source admite fallback, senamhi o none."
  }
}

variable "uvi_url" {
  description = "Dirección HTTPS de la fuente del IUV; vacía, el núcleo usa la propia de la fuente (solo fallback tiene una)."
  type        = string
  default     = ""

  validation {
    condition     = var.uvi_url == "" || can(regex("^https://[A-Za-z0-9./_-]+$", var.uvi_url))
    error_message = "uvi_url debe estar vacía o ser una URL https sin consulta ni caracteres especiales."
  }
}
