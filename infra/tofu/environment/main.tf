# Conjunto environment (06 §10, D-20). Efímero: se apaga destruyéndolo y se
# recrea con var.power_on (D-14). Solo estructura en F0; los recursos se
# escriben en F1 y se aplican solo por orden del tesista.
#
# Red (D-13): red local.names.vpc con local.public_subnet_cidrs y
# local.private_subnet_cidrs en var.az_count zonas; sin NAT ni API Gateway;
# punto de enlace de pasarela para S3; sin puntos de enlace de interfaz.
#
# Grupos de seguridad:
#   - local.names.core_sg: entrada 443 solo desde la lista de prefijos
#     administrada de la CDN; sin SSH; salida 443 a cualquier destino (riesgo
#     aceptado en D-13) y 5432 hacia local.names.db_sg.
#   - local.names.db_sg: entrada 5432 solo desde local.names.core_sg; sin salida.
#
# Cómputo (D-03, INV-13): grupo de autoescalado con local.compute_count
# instancias var.instance_type y var.cpu_credits, IMDSv2 con límite de saltos 1,
# rol local.names.core_role que solo lee la ruta de parámetros del entorno,
# arranque por cloud-init con la imagen por resumen y vigilante de salud con
# reversión (SPEC-003 §2.8). Con local.db_in_container la base corre en un
# contenedor de la misma instancia con volcados al depósito de respaldos (P1).
#
# Base (D-04, D-14): si local.rds_enabled, PostgreSQL var.db_engine_version en
# las subredes privadas, sin acceso público, multi-AZ según var.db_multi_az,
# var.db_backup_retention_days de PITR, instantánea final
# local.names.final_snapshot salvo local.db_skip_final_snap, y restauración
# desde var.db_restore_snapshot_identifier o var.db_restore_time.
#
# CDN (D-13, DLT-003): si local.cdn_enabled, distribución con
# var.cdn_pricing_mode, TLS 1.2 mínimo, política de cabeceras de respuesta
# de headers.tf solo en el comportamiento por defecto de la web (SPEC-003 R35,
# §2.6; local.web_response_headers_policy_id), cabecera secreta hacia el origen, sin caché en
# local.no_cache_paths, certificado en us-east-1 (proveedor aws.us_east_1) y
# registro del origen con TTL var.origin_dns_ttl. Si local.waf_enabled, regla
# de filtrado con local.waf_rules (la regla estricta aplica a
# local.waf_strict_paths).
#
# Alarmas (DLT-020): edad del mensaje más antiguo de la cola
# (var.alarm_queue_oldest_age_seconds), cola de fallidos no vacía,
# IncomingBytes de los registros y CPUCreditBalance
# (var.alarm_cpu_credit_balance_min). El silencio de la sonda externa vive en
# persistent, igual que el presupuesto de la cuenta (R31, DLT-020): persistent
# lo declara e importa en prod, sin crearlo ni cambiarlo. La cola de fallidos
# alarma con un mensaje (03 D-05).
