# Compensación de AUD-F1-13 (ADR-0014): el rol del núcleo puede llamar iot:UpdateCertificate
# sobre cert/* porque IoT no admite acotar certificados por etiqueta ni por prefijo. Cualquier
# UpdateCertificate que no venga del rol del núcleo avisa al tema de avisos. Los eventos de
# administración de CloudTrail llegan al bus por defecto sin necesidad de un trail propio.

locals {
  core_session_arn_prefix = "arn:${data.aws_partition.current.partition}:sts::${data.aws_caller_identity.current.account_id}:assumed-role/${local.name_prefix}-core-role/"
}

resource "aws_cloudwatch_event_rule" "iot_certificate_update" {
  name        = "${local.name_prefix}-iot-update-certificate"
  description = "Avisa si alguien distinto de la plataforma cambia el estado de un certificado de nodo."

  event_pattern = jsonencode({
    source        = ["aws.iot"]
    "detail-type" = ["AWS API Call via CloudTrail"]
    detail = {
      eventSource = ["iot.amazonaws.com"]
      eventName   = ["UpdateCertificate"]
      userIdentity = {
        arn = [{ "anything-but" = { prefix = local.core_session_arn_prefix } }]
      }
    }
  })
}

resource "aws_cloudwatch_event_target" "iot_certificate_update" {
  rule      = aws_cloudwatch_event_rule.iot_certificate_update.name
  target_id = "alerts"
  arn       = aws_sns_topic.alerts.arn

  input_transformer {
    input_paths = {
      who    = "$.detail.userIdentity.arn"
      status = "$.detail.requestParameters.newStatus"
      cert   = "$.detail.requestParameters.certificateId"
      time   = "$.detail.eventTime"
    }
    input_template = "\"Se cambió un certificado de nodo fuera de la plataforma: <who> dejó el certificado <cert> en estado <status> (<time>). Revisa que sea un alta de nodo autorizada; si no lo es, revoca el certificado y revisa los accesos de esa identidad.\""
  }
}
