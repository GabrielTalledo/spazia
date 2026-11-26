# Cómputo del núcleo (SPEC-007 R15 y R17; D-03, D-14, INV-13): t4g.small ARM, IMDSv2, sin
# llaves, disco cifrado que se borra con la instancia y grupo de tamaño 1 sin balanceador.
# La instancia no guarda estado: al arrancar asocia la IP elástica y baja la imagen por
# resumen desde Parameter Store. El reemplazo lo dispara la sonda (R9) o la CI (R29).

resource "aws_eip" "core" {
  count = local.cdn_enabled ? 1 : 0

  domain = "vpc"

  tags = { Name = local.names.eip }
}

locals {
  user_data = local.cdn_enabled ? templatefile("${path.module}/cloud-init/user-data.sh.tftpl", {
    region          = var.region
    allocation_id   = aws_eip.core[0].allocation_id
    parameter_path  = local.persistent.parameter_path
    repository_url  = local.persistent.repository_url
    registry_host   = split("/", local.persistent.repository_url)[0]
    queue_url       = local.persistent.ingest_queue_url
    log_group       = aws_cloudwatch_log_group.core.name
    allowed_origin  = "https://${aws_cloudfront_distribution.web[0].domain_name}"
    health_seconds  = 300
    memory_limit_mb = 1536
  }) : ""
}

resource "aws_launch_template" "core" {
  count = local.cdn_enabled ? 1 : 0

  name          = local.names.core_template
  image_id      = "resolve:ssm:/aws/service/ami-amazon-linux-latest/al2023-ami-kernel-default-arm64"
  instance_type = var.instance_type
  user_data     = base64encode(local.user_data)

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
  count = local.cdn_enabled ? 1 : 0

  name                = local.names.core_asg
  min_size            = var.asg_size
  max_size            = var.asg_size
  desired_capacity    = var.asg_size
  vpc_zone_identifier = aws_subnet.public[*].id

  # La salud la marca la sonda externa (R9); el grupo reemplaza lo no sano (INV-16).
  health_check_type         = "EC2"
  health_check_grace_period = 300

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
