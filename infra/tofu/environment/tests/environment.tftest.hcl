# Pruebas del entorno de prod (SPEC-007 R13 a R16, R19 a R25 y R30) con proveedor simulado:
# no llaman a AWS. Solo se afirma sobre valores conocidos en el plan.

mock_provider "aws" {
  mock_resource "aws_cloudfront_function" {
    defaults = { arn = "arn:aws:cloudfront::111111111111:function/mock" }
  }
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_partition" {
    defaults = { partition = "aws" }
  }
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_data "aws_ssm_parameter" {
    defaults = { value = "{\"current\":\"valor-vigente-simulado\",\"next\":\"valor-siguiente-simulado\"}" }
  }
}

mock_provider "aws" {
  alias = "us_east_1"
}

variables {
  environment                  = "prod"
  alarm_cpu_credit_balance_min = 17
}

run "defaults_apagados" {
  command = plan

  assert {
    condition     = var.power_on == false && var.waf_enabled == false
    error_message = "power_on y waf_enabled deben ser false por defecto (ADR-0006, SPEC-007 R22)."
  }
}

run "r13_red_sin_nat_ni_ruta_privada_a_internet" {
  command = plan

  assert {
    condition     = aws_vpc.this.cidr_block == "10.40.0.0/16" && length(aws_subnet.public) == 2 && length(aws_subnet.private) == 2
    error_message = "La red debe tener 10.40.0.0/16 con 2 subredes públicas y 2 privadas."
  }

  assert {
    condition     = alltrue([for s in concat(aws_subnet.public, aws_subnet.private) : endswith(split("/", s.cidr_block)[1], "20")])
    error_message = "Las subredes deben ser /20."
  }

  assert {
    condition     = aws_vpc.this.enable_dns_support && alltrue([for f in fileset(".", "*.tf") : !strcontains(file(f), "aws_nat_gateway") && !strcontains(file(f), "aws_apigatewayv2") && !strcontains(file(f), "aws_api_gateway")])
    error_message = "No debe haber NAT ni API de entrada (D-13)."
  }

  # Una sola ruta a Internet y es de la tabla pública: las privadas no tienen ruta.
  assert {
    condition     = length(regexall("resource \"aws_route\" ", file("network.tf"))) == 1 && length(aws_route_table.private.route) == 0
    error_message = "Las tablas privadas no deben tener ruta a Internet (R13)."
  }

  assert {
    condition     = aws_vpc_endpoint.s3.vpc_endpoint_type == "Gateway" && alltrue([for f in fileset(".", "*.tf") : !strcontains(file(f), "\"Interface\"")])
    error_message = "Solo el extremo de enlace de S3, sin extremos de interfaz."
  }
}

run "r14_grupos_de_seguridad_solo_cdn_y_base_sin_salida" {
  command = plan

  assert {
    condition = (
      aws_vpc_security_group_ingress_rule.core_https_from_cdn.from_port == 443
      && aws_vpc_security_group_ingress_rule.core_http_from_cdn[0].from_port == 80
      && aws_vpc_security_group_ingress_rule.core_https_from_cdn.cidr_ipv4 == null
      && aws_vpc_security_group_ingress_rule.core_http_from_cdn[0].cidr_ipv4 == null
    )
    error_message = "El núcleo admite 443 y 80 solo desde la lista de prefijos de la CDN, nunca desde un CIDR."
  }

  assert {
    condition     = aws_vpc_security_group_egress_rule.core_https_out.from_port == 443 && aws_vpc_security_group_egress_rule.core_to_db.from_port == 5432
    error_message = "El núcleo sale por 443 y 5432 hacia la base."
  }

  assert {
    condition     = aws_vpc_security_group_ingress_rule.db_from_core.from_port == 5432 && aws_vpc_security_group_ingress_rule.db_from_core.cidr_ipv4 == null
    error_message = "La base admite 5432 solo desde el grupo del núcleo."
  }

  # La base no tiene salida: ninguna regla de salida pertenece a su grupo.
  assert {
    condition     = aws_security_group.db.name == "tesis-spazia-prod-db-sg" && length(regexall("egress_rule\" \"[a-z_]+\" \\{\\s+security_group_id\\s+=\\s+aws_security_group.db", file("security.tf"))) == 0
    error_message = "El grupo de la base no debe tener reglas de salida."
  }
}

run "r15_plantilla_y_grupo_del_nucleo" {
  command = plan

  variables {
    power_on = true
  }

  assert {
    condition = (
      aws_launch_template.core[0].instance_type == "t4g.small"
      && aws_launch_template.core[0].credit_specification[0].cpu_credits == "standard"
      && aws_launch_template.core[0].metadata_options[0].http_tokens == "required"
      && aws_launch_template.core[0].metadata_options[0].http_put_response_hop_limit == 1
      && aws_launch_template.core[0].key_name == null
    )
    error_message = "t4g.small, créditos standard, IMDSv2 con 1 salto y sin par de llaves."
  }

  assert {
    condition     = startswith(aws_launch_template.core[0].image_id, "resolve:ssm:") && strcontains(aws_launch_template.core[0].image_id, "arm64")
    error_message = "La imagen debe ser Amazon Linux ARM resuelta por parámetro público."
  }

  assert {
    condition = (
      aws_launch_template.core[0].block_device_mappings[0].ebs[0].encrypted == "true"
      && aws_launch_template.core[0].block_device_mappings[0].ebs[0].delete_on_termination == "true"
    )
    error_message = "El disco debe estar cifrado y borrarse con la instancia."
  }

  assert {
    condition = (
      aws_autoscaling_group.core[0].min_size == 1
      && aws_autoscaling_group.core[0].max_size == 1
      && aws_autoscaling_group.core[0].desired_capacity == 1
      && length(aws_autoscaling_group.core[0].load_balancers) == 0
      && length(aws_autoscaling_group.core[0].target_group_arns) == 0
    )
    error_message = "El grupo debe ser de tamaño 1 fijo y sin balanceador."
  }

  assert {
    condition     = aws_launch_template.core[0].name == "tesis-spazia-prod-core" && length(regexall("(?m)^\\s*key_name\\s*=", file("compute.tf"))) == 0
    error_message = "La instancia no debe tener par de llaves (sin SSH)."
  }
}

run "r16_rol_de_la_instancia_acotado_por_arn" {
  command = plan

  variables {
    power_on = true
  }

  # Solo la lista cerrada de H3 puede llevar recurso «*».
  assert {
    condition = alltrue(flatten([
      for s in data.aws_iam_policy_document.core.statement :
      [for r in s.resources : r != "*" || length(setsubtract(s.actions, ["ecr:GetAuthorizationToken", "cloudwatch:PutMetricData", "ec2:DescribeAddresses", "ec2:DescribeInstances", "iot:DescribeEndpoint"])) == 0]
    ]))
    error_message = "Solo ecr:GetAuthorizationToken, cloudwatch:PutMetricData, ec2:DescribeAddresses, ec2:DescribeInstances e iot:DescribeEndpoint (no admite recurso) admiten «*» (H3)."
  }

  assert {
    condition     = alltrue([for s in data.aws_iam_policy_document.core.statement : !contains(s.actions, "*") && !anytrue([for a in s.actions : endswith(a, ":*")])])
    error_message = "Ninguna acción puede ser un comodín."
  }

  assert {
    condition     = endswith(aws_iam_role.core[0].permissions_boundary, ":policy/tesis-spazia-boundary")
    error_message = "El rol debe llevar el límite de permisos de bootstrap."
  }

  assert {
    condition     = length([for s in data.aws_iam_policy_document.core.statement : s if contains(s.actions, "ssm:GetParameter") && alltrue([for r in s.resources : startswith(r, "arn:aws:ssm:us-east-1:111111111111:parameter/tesis-spazia/prod")])]) == 1
    error_message = "La lectura de parámetros debe limitarse a /tesis-spazia/prod."
  }
}

run "r19_base_postgres_no_publica_con_instantanea_final" {
  command = plan

  variables {
    power_on = true
  }

  assert {
    condition = (
      aws_db_instance.this[0].engine == "postgres"
      && aws_db_instance.this[0].engine_version == "18"
      && aws_db_instance.this[0].instance_class == "db.t4g.micro"
      && aws_db_instance.this[0].allocated_storage == 20
      && aws_db_instance.this[0].storage_encrypted
      && !aws_db_instance.this[0].multi_az
      && !aws_db_instance.this[0].publicly_accessible
      && aws_db_instance.this[0].backup_retention_period == 7
    )
    error_message = "PostgreSQL 18 db.t4g.micro de 20 GB cifrados, una zona, no pública y 7 días de respaldo."
  }

  assert {
    condition     = !aws_db_instance.this[0].skip_final_snapshot && !aws_db_instance.this[0].delete_automated_backups && aws_db_instance.this[0].manage_master_user_password
    error_message = "Instantánea final, respaldos conservados y contraseña administrada por el servicio."
  }

  assert {
    condition     = aws_db_instance.this[0].final_snapshot_identifier == "tesis-spazia-prod-db-final"
    error_message = "Sin sello, la instantánea final usa el nombre base."
  }
}

run "r19_sello_y_restauracion_desde_instantanea" {
  command = plan

  variables {
    power_on                       = true
    db_final_snapshot_stamp        = "202611251030"
    db_restore_snapshot_identifier = "spazia-prod-final-202611240900"
  }

  assert {
    condition     = aws_db_instance.this[0].final_snapshot_identifier == "spazia-prod-final-202611251030"
    error_message = "La instantánea final debe llamarse spazia-prod-final-<AAAAMMDDhhmm> (H8)."
  }

  assert {
    condition     = aws_db_instance.this[0].snapshot_identifier == "spazia-prod-final-202611240900"
    error_message = "La base se restaura desde la instantánea y (R26)."
  }
}

run "r20_r21_cdn_web_y_api_sin_cache" {
  command = plan

  variables {
    power_on = true
  }

  assert {
    condition     = [for b in aws_cloudfront_distribution.web[0].ordered_cache_behavior : b.path_pattern] == ["/api/*", "/auth/*", "/api/v1/stream", "/sensorthings/*"]
    error_message = "Las rutas de la API, la sesión, el flujo y la fachada SensorThings (ADR-0026) van al núcleo."
  }

  assert {
    condition = alltrue([
      for b in aws_cloudfront_distribution.web[0].ordered_cache_behavior :
      b.cache_policy_id == "4135ea2d-6df8-44a3-9df3-4b5a84be39ad" && b.response_headers_policy_id == null && b.viewer_protocol_policy == "redirect-to-https"
    ])
    error_message = "Sin caché y sin la política de cabeceras de la web en la API (R20)."
  }

  assert {
    condition     = aws_cloudfront_distribution.web[0].default_cache_behavior[0].viewer_protocol_policy == "redirect-to-https" && aws_cloudfront_distribution.web[0].viewer_certificate[0].minimum_protocol_version == "TLSv1.2_2021"
    error_message = "HTTPS al visitante con TLS 1.2 mínimo (R21)."
  }

  assert {
    condition     = one([for o in aws_cloudfront_distribution.web[0].origin : [for h in o.custom_header : h.name] if o.origin_id == "core"]) == ["X-Origin-Verify"]
    error_message = "El origen del núcleo debe recibir la cabecera secreta (R20)."
  }

  assert {
    condition     = one([for o in aws_cloudfront_distribution.web[0].origin : [for c in o.custom_origin_config : c.origin_protocol_policy] if o.origin_id == "core"]) == ["http-only"]
    error_message = "Sin dominio (AA-04) el origen sirve HTTP:80 a la CDN (R30)."
  }

  assert {
    condition     = aws_cloudfront_distribution.web[0].web_acl_id == null && length(aws_wafv2_web_acl.this) == 0
    error_message = "Sin waf_enabled no hay filtrado."
  }
}

run "r22_filtrado_con_cinco_reglas" {
  command = plan

  variables {
    power_on    = true
    waf_enabled = true
  }

  assert {
    condition     = length(aws_wafv2_web_acl.this) == 1 && aws_wafv2_web_acl.this[0].scope == "CLOUDFRONT"
    error_message = "Con waf_enabled debe existir la lista de filtrado de la CDN."
  }

  assert {
    condition     = sort([for r in aws_wafv2_web_acl.this[0].rule : r.name]) == sort([for r in local.waf_rules : r.name]) && length(aws_wafv2_web_acl.this[0].rule) == 5
    error_message = "Deben existir las 5 reglas de local.waf_rules."
  }
}

run "r23_r24_alarma_de_creditos_y_estado" {
  command = plan

  variables {
    power_on = true
  }

  assert {
    condition     = aws_cloudwatch_metric_alarm.cpu_credit_balance[0].threshold == 17 && aws_cloudwatch_metric_alarm.cpu_credit_balance[0].metric_name == "CPUCreditBalance"
    error_message = "La alarma de créditos usa el umbral dado al aplicar."
  }

  assert {
    condition     = aws_ssm_parameter.state.name == "/tesis-spazia/prod/environment/state"
    error_message = "El estado debe publicarse en /tesis-spazia/prod/environment/state."
  }
}

run "r23_sin_umbral_no_hay_alarma" {
  command = plan

  variables {
    power_on                     = true
    alarm_cpu_credit_balance_min = null
  }

  assert {
    condition     = length(aws_cloudwatch_metric_alarm.cpu_credit_balance) == 0 && length(aws_autoscaling_group.core) == 1
    error_message = "Sin umbral medido (DLT-020) el entorno se enciende sin la alarma de créditos."
  }
}

run "r25_apagado_retira_solo_lo_efimero" {
  command = plan

  variables {
    power_on = false
  }

  assert {
    condition = (
      length(aws_db_instance.this) == 0
      && length(aws_autoscaling_group.core) == 0
      && length(aws_launch_template.core) == 0
      && length(aws_eip.core) == 0
      && length(aws_cloudfront_distribution.web) == 0
      && length(aws_wafv2_web_acl.this) == 0
      && length(aws_cloudwatch_metric_alarm.cpu_credit_balance) == 0
      && length(aws_iam_role.core) == 0
    )
    error_message = "Con power_on=false no debe quedar base, cómputo, IP, CDN, filtrado ni alarma."
  }

  assert {
    condition     = jsondecode(aws_ssm_parameter.state.value).power_on == false
    error_message = "El estado apagado se publica para la sonda (R10, R24)."
  }

  # Con el entorno apagado nada lleva spazia:protected: no hay recursos protegidos que retirar.
  assert {
    condition     = aws_vpc.this.enable_dns_support && alltrue([for f in fileset(".", "*.tf") : !strcontains(file(f), "protected_tags") || f == "locals.tf"])
    error_message = "El entorno no debe crear recursos con spazia:protected (los datos viven en persistent)."
  }
}
