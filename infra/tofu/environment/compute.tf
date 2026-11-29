# Cómputo del núcleo (SPEC-007 R15 y R17; D-03, D-14, INV-13): t4g.small ARM, IMDSv2, sin
# llaves, disco cifrado que se borra con la instancia y grupo de tamaño 1 sin balanceador.
# La instancia no guarda estado: al arrancar asocia la IP elástica y baja la imagen por
# resumen desde Parameter Store. El reemplazo lo dispara la sonda (R9) o la CI (R29).

resource "aws_eip" "core" {
  count = local.core_on ? 1 : 0

  domain = "vpc"

  tags = { Name = local.names.eip }
}

# Datos de usuario (cloud-init/user-data.sh.tftpl; SPEC-007 R17, R34, R37, R40; D-03, D-14, SD-13): IP elástica, base,
# imagen por resumen y reinicio/reversión por systemd (SPEC-003 §2.8); sin estado local, todo sale de Parameter Store.
# Los secretos llegan al contenedor por un archivo en memoria (/run/spazia/core.env). La plantilla evita comentarios
# largos: EC2 limita los datos de usuario a 16384 bytes antes de comprimir (db_wiring y backup_mail lo prueban).
# db-lib.sh pasa la contraseña por PGPASSFILE (0600) con escape de «:» y «\», nunca por argumentos.
# R10: SPAZIA_TRUST_CLOUDFRONT_VIEWER_ADDRESS va junto a SPAZIA_ORIGIN_SECRET_ENABLED (la IP del visitante solo es
# fiable si la petición pasó por CloudFront). SPAZIA_MAIL_UNSUBSCRIBE_PREVIOUS_KIDS es opcional y queda sin definir
# hasta la primera rotación del kid de la baja (ADR-0020).
locals {
  user_data = local.core_on ? templatefile("${path.module}/cloud-init/user-data.sh.tftpl", {
    region          = var.region
    allocation_id   = aws_eip.core[0].allocation_id
    parameter_path  = local.persistent.parameter_path
    repository_url  = local.persistent.repository_url
    registry_host   = split("/", local.persistent.repository_url)[0]
    queue_url       = local.persistent.ingest_queue_url
    log_group       = aws_cloudwatch_log_group.core.name
    allowed_origin  = "https://${aws_cloudfront_distribution.web[0].domain_name}"
    iot_environment = var.environment
    health_seconds  = 300
    memory_limit_mb = 1536

    # Estado del respaldo en la vista del administrador (FE-97, ADR-0017): depósito, copia externa (DAT-01) y
    # ventana de recuperación a un instante (DLT-041), solo con base administrada.
    backup_bucket    = var.backup_enabled ? local.persistent.buckets.backups : ""
    backup_offsite   = var.backup_offsite_enabled
    pitr_window_days = local.rds_enabled ? tostring(var.db_backup_retention_days) : ""

    # Pronóstico oficial del IUV (FE-49): fuente y dirección opcional. El token de Telegram (FE-37) no pasa por
    # aquí: core.env lleva solo el nombre del parámetro, y solo si existe al arrancar el núcleo.
    uvi_source = var.uvi_source
    uvi_url    = var.uvi_url

    # Correo de las notificaciones (D-17, AA-06): solo nombres y topes; la clave vive en Parameter Store.
    mail_provider     = var.mail_provider
    mail_from         = var.mail_from
    mail_daily_budget = var.mail_daily_budget
    mail_unsub_kid    = var.mail_unsubscribe_active_kid

    # Fotos en S3 con entrega firmada por la CDN (ADR-0013): con clave, core.env lleva SPAZIA_PHOTOS_*
    # (spazia.photos.*: storage, bucket, key-pair-id, private-key-parameter, base-url); sin ella, almacén local.
    photos_bucket          = local.persistent.buckets.photos
    photos_key_pair_id     = local.photos_enabled ? aws_cloudfront_public_key.photos[0].id : ""
    photos_private_key_ssm = local.photos_private_key_param

    # Reportes (ADR-0015): depósito y prefijo de spazia.reports.*; la URL firmada la emite el núcleo.
    reports_bucket = local.persistent.reports_bucket

    # Modelos firmados (SPEC-023, ADR-0021): spazia.devices.models.bucket y .jobs.{account-id, presign-role-arn}.
    artifacts_bucket      = local.persistent.buckets.artifacts
    aws_account_id        = local.account_id
    jobs_presign_role_arn = local.jobs_presign_role_arn

    # Conexión a la base y bootstrap (R34, R37, R40; ADR-0009): sin secretos, solo ubicación y modo.
    db_host              = local.rds_enabled ? aws_db_instance.this[0].address : ""
    db_port              = local.rds_enabled ? aws_db_instance.this[0].port : 5432
    db_name              = "spazia"
    db_bootstrap         = local.db_bootstrap_active
    db_master_secret_arn = local.db_master_secret_arn
    rds_ca_url           = local.rds_ca_bundle_url
    # Sin las líneas de comentario: los datos de usuario tienen un tope de 16384 bytes.
    bootstrap_sql_b64 = base64encode(replace(file("${path.module}/../../../backend/src/main/resources/db/bootstrap/bootstrap.sql"), "/(?m)^--[^\n]*\n/", ""))
  }) : ""
}

resource "aws_launch_template" "core" {
  count = local.core_on ? 1 : 0

  name          = local.names.core_template
  image_id      = "resolve:ssm:/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-arm64"
  instance_type = var.instance_type
  # Comprimido (gzip): EC2 limita a 16384 bytes los datos ya codificados y cloud-init lo descomprime.
  user_data = base64gzip(local.user_data)

  update_default_version = true

  iam_instance_profile {
    name = aws_iam_instance_profile.core[0].name
  }

  credit_specification {
    cpu_credits = var.cpu_credits
  }

  metadata_options {
    http_endpoint               = "enabled"
    http_tokens                 = "required"
    http_put_response_hop_limit = 1
    instance_metadata_tags      = "disabled"
  }

  network_interfaces {
    associate_public_ip_address = true
    delete_on_termination       = true
    security_groups             = concat([aws_security_group.core.id], aws_security_group.core_http[*].id)
  }

  block_device_mappings {
    device_name = "/dev/xvda"

    ebs {
      volume_size           = 20
      volume_type           = "gp3"
      encrypted             = true
      delete_on_termination = true
    }
  }

  tag_specifications {
    resource_type = "instance"
    tags          = merge(local.common_tags, { Name = local.names.core_asg })
  }

  tag_specifications {
    resource_type = "volume"
    tags          = merge(local.common_tags, { Name = local.names.core_asg })
  }
}

resource "aws_autoscaling_group" "core" {
  count = local.core_on ? 1 : 0

  name                = local.names.core_asg
  min_size            = var.asg_size
  max_size            = var.asg_size
  desired_capacity    = var.asg_size
  vpc_zone_identifier = aws_subnet.public[*].id

  # La salud la marca la sonda externa (R9); el grupo reemplaza lo no sano (INV-16).
  health_check_type = "EC2"
  # Un arranque completo (instancia, imagen y núcleo) puede pasar de 5 minutos.
  health_check_grace_period = 600

  # La política del rol (incluido el permiso sobre el secreto del administrador) debe existir
  # antes de que arranque la instancia: la unidad de arranque lo usa de inmediato (R39).
  depends_on = [aws_iam_role_policy.core]

  launch_template {
    name    = aws_launch_template.core[0].name
    version = "$Latest"
  }

  tag {
    key                 = "Name"
    value               = local.names.core_asg
    propagate_at_launch = true
  }

  dynamic "tag" {
    for_each = local.common_tags
    content {
      key                 = tag.key
      value               = tag.value
      propagate_at_launch = true
    }
  }
}
