# Recursos persistentes de F5 (SPEC-026, SPEC-027; INV-12, INV-15): grupo canario de la etapa 1 del despliegue del
# agente, alarma de la cuarentena de nodos por tasa (CP-39) y nombre del token de Telegram. Persistentes: sobreviven
# con el entorno apagado (power_on=false).

# Grupo de prueba de la etapa 1 (contrato de LOTE-F5-01). Hoy el núcleo toma los nodos de prueba de node.fleet_group
# (SPEC-027) y crea los trabajos sobre cosas, así que su rol no tiene permisos sobre grupos (environment/iam_fleet.tf).
# Nombre según CONVENCIONES (tesis-spazia-<entorno>-<recurso>).
resource "aws_iot_thing_group" "fleet_canary" {
  name = "${local.name_prefix}-fleet-canary"

  properties {
    description = "Grupo piloto: recibe primero las nuevas versiones del programa del nodo"
  }

  tags = local.common_tags
}

# Cuarentena por tasa (INV-15, CP-39): el núcleo publica en Spazia/Core la métrica QuarantinedNodes (nodos en
# cuarentena o cortados, sin dimensiones) con PutMetricData, ya permitido a su rol. Alarma si hay alguno durante
# 1 min (SPEC-027 §2.5). Sin datos (entorno apagado) no alarma.
resource "aws_cloudwatch_metric_alarm" "node_quarantine" {
  alarm_name          = "${local.name_prefix}-node-quarantine"
  alarm_description   = "Hay al menos un nodo en cuarentena por enviar demasiados mensajes. Revisa la consola de dispositivos."
  namespace           = "Spazia/Core"
  metric_name         = "QuarantinedNodes"
  statistic           = "Maximum"
  period              = 60
  evaluation_periods  = 1
  threshold           = 1
  comparison_operator = "GreaterThanOrEqualToThreshold"
  treat_missing_data  = "notBreaching"
  alarm_actions       = local.alarm_actions

  tags = local.common_tags
}

output "fleet_canary_group" {
  description = "Nombre y ARN del grupo canario de la etapa 1 (INV-12)."
  value = {
    name = aws_iot_thing_group.fleet_canary.name
    arn  = aws_iot_thing_group.fleet_canary.arn
  }
}

# Token del bot de Telegram (AA-09, ADR-0027): SecureString que carga el tesista, como la clave del asistente. La IaC
# solo publica su nombre; el núcleo lo lee con ReadEnvironmentParameters (environment/iam.tf) y nunca entra al estado.
output "telegram_token_parameter_name" {
  description = "Nombre del parámetro del token de Telegram que carga el tesista (solo el nombre, nunca el valor)."
  value       = "${local.parameter_path}/telegram/token"
}
