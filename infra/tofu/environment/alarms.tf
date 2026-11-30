# Alarma de créditos de CPU (SPEC-007 R23; DLT-020, D-03) y parámetro de estado del entorno
# (R24; D-19). El umbral no tiene cifra: se mide en PV-03 y PV-06; mientras sea null la
# alarma no se crea. El aviso llega al tema de persistent, que sigue vivo con el entorno apagado.

resource "aws_cloudwatch_metric_alarm" "cpu_credit_balance" {
  count = local.core_on && var.alarm_cpu_credit_balance_min != null ? 1 : 0

  alarm_name          = local.names.cpu_alarm
  alarm_description   = "A la instancia de la plataforma le quedan pocos créditos de CPU y puede volverse lenta. Revisa su carga y, si se repite, su tamaño."
  namespace           = "AWS/EC2"
  metric_name         = "CPUCreditBalance"
  dimensions          = { AutoScalingGroupName = local.names.core_asg }
  statistic           = "Minimum"
  period              = 300
  evaluation_periods  = 3
  threshold           = var.alarm_cpu_credit_balance_min
  comparison_operator = "LessThanThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = [local.persistent.alerts_topic_arn]
}

# Estado para la sonda, la CI y la deriva (R24, R31, R32). Existe siempre: apagado
# publica power_on=false y la sonda vuelve a solo latido (R10).
resource "aws_ssm_parameter" "state" {
  name        = local.names.state_param
  description = "Indica si la plataforma está encendida y desde cuándo; lo leen la comprobación externa y la integración continua"
  type        = "String"
  tier        = "Standard"

  value = jsonencode({
    power_on         = local.core_on
    cdn_persistent   = var.cdn_persistent
    cdn_domain       = local.cdn_enabled ? aws_cloudfront_distribution.web[0].domain_name : null
    distribution_id  = local.cdn_enabled ? aws_cloudfront_distribution.web[0].id : null
    asg_name         = local.core_on ? aws_autoscaling_group.core[0].name : null
    max_window_hours = var.max_window_hours

    # Variables de la ventana que la CI repite para que la deriva compare igual con igual (R32).
    waf_enabled                    = local.waf_enabled
    db_restore_snapshot_identifier = var.db_restore_snapshot_identifier
    db_final_snapshot_stamp        = var.db_final_snapshot_stamp
  })
}
