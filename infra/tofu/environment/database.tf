# Base PostgreSQL de la ventana (SPEC-007 R19, R26; D-01, D-03, VI-01, INV-13): una zona,
# cifrada, sin acceso público, en subredes privadas. Al retirarla deja su instantánea final
# y conserva los respaldos automáticos; al abrir otra ventana se restaura desde ella.
# No lleva spazia:protected (se retira por diseño); sus instantáneas finales sí.

resource "aws_db_subnet_group" "this" {
  count = local.rds_enabled ? 1 : 0

  name       = local.names.db_subnets
  subnet_ids = aws_subnet.private[*].id
}

locals {
  restoring    = var.db_restore_snapshot_identifier != null
  has_pit_time = local.db_restore_from_pit
  final_ident  = var.db_final_snapshot_stamp == null ? local.names.final_snapshot : "spazia-${var.environment}-final-${var.db_final_snapshot_stamp}"
}

# Grupo de parámetros propio (SPEC-007 R35, ADR-0009): TLS obligatorio y pg_cron precargado en
# la base spazia antes de la primera migración (D-04, D-13). Los dos estáticos exigen reiniciar
# la base una vez creado el grupo (README).
resource "aws_db_parameter_group" "this" {
  count = local.rds_enabled ? 1 : 0

  name_prefix = local.names.db_params
  family      = "postgres18"
  description = "Spazia: TLS obligatorio y pg_cron en la base spazia"

  parameter {
    name         = "rds.force_ssl"
    value        = "1"
    apply_method = "pending-reboot"
  }

  parameter {
    name         = "shared_preload_libraries"
    value        = "pg_stat_statements,pg_cron"
    apply_method = "pending-reboot"
  }

  parameter {
    name         = "cron.database_name"
    value        = "spazia"
    apply_method = "pending-reboot"
  }

  lifecycle {
    create_before_destroy = true
  }
}

resource "aws_db_instance" "this" {
  count = local.rds_enabled ? 1 : 0

  identifier     = local.names.db
  engine         = "postgres"
  engine_version = var.db_engine_version
  instance_class = var.db_instance_class

  allocated_storage = var.db_allocated_storage_gb
  storage_type      = "gp3"
  storage_encrypted = true

  # La contraseña maestra la administra el servicio: nunca entra al estado ni al código.
  # Con restauración, el usuario y el nombre vienen de la instantánea o del origen.
  username                    = local.restoring || local.has_pit_time ? null : "spazia_admin"
  db_name                     = local.restoring || local.has_pit_time ? null : "spazia"
  manage_master_user_password = true
  snapshot_identifier         = var.db_restore_snapshot_identifier

  dynamic "restore_to_point_in_time" {
    for_each = local.has_pit_time ? [1] : []
    content {
      source_db_instance_automated_backups_arn = var.db_restore_source_automated_backups_arn
      restore_time                             = var.db_restore_time
    }
  }

  db_subnet_group_name   = aws_db_subnet_group.this[0].name
  vpc_security_group_ids = [aws_security_group.db.id]
  parameter_group_name   = aws_db_parameter_group.this[0].name
  publicly_accessible    = false
  multi_az               = var.db_multi_az

  backup_retention_period   = var.db_backup_retention_days
  copy_tags_to_snapshot     = true
  delete_automated_backups  = false
  skip_final_snapshot       = local.db_skip_final_snap
  final_snapshot_identifier = local.db_skip_final_snap ? null : local.final_ident
  deletion_protection       = false

  auto_minor_version_upgrade = true
  apply_immediately          = false

  tags = { Name = local.names.db }
}
