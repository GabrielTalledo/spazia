# Pruebas de F5 en persistent (SPEC-027, ADR-0028; INV-06, INV-12, INV-15) con proveedor simulado: no llaman a AWS.

mock_provider "aws" {
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_partition" {
    defaults = { partition = "aws" }
  }
  mock_data "aws_region" {
    defaults = { region = "us-east-1" }
  }
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111111111111:role/mock" }
  }
  mock_resource "aws_iot_policy" {
    defaults = { arn = "arn:aws:iot:us-east-1:111111111111:policy/tesis-spazia-prod-node" }
  }
  mock_resource "aws_sns_topic" {
    defaults = { arn = "arn:aws:sns:us-east-1:111111111111:mock" }
  }
  mock_resource "aws_lambda_function" {
    defaults = { arn = "arn:aws:lambda:us-east-1:111111111111:function:mock" }
  }
  mock_resource "aws_cloudwatch_event_rule" {
    defaults = { arn = "arn:aws:events:us-east-1:111111111111:rule/mock" }
  }
  mock_resource "aws_cloudwatch_log_group" {
    defaults = { arn = "arn:aws:logs:us-east-1:111111111111:log-group:mock" }
  }
  mock_resource "aws_ssm_parameter" {
    defaults = { arn = "arn:aws:ssm:us-east-1:111111111111:parameter/mock" }
  }
}

mock_provider "archive" {}

mock_provider "random" {
  mock_resource "random_password" {
    defaults = { result = "valorsimuladoconlongituddecuarentayochocaracteres00" }
  }
}

override_resource {
  target = aws_sqs_queue.ingest
  values = {
    arn = "arn:aws:sqs:us-east-1:111111111111:tesis-spazia-prod-ingest"
    url = "https://sqs.us-east-1.amazonaws.com/111111111111/tesis-spazia-prod-ingest"
  }
}

override_resource {
  target = aws_sqs_queue.ingest_dlq
  values = {
    arn = "arn:aws:sqs:us-east-1:111111111111:tesis-spazia-prod-ingest-dlq"
    url = "https://sqs.us-east-1.amazonaws.com/111111111111/tesis-spazia-prod-ingest-dlq"
  }
}

variables {
  adopt_account_budget       = false
  environment                = "prod"
  budget_notification_emails = ["avisos@example.com"]
}

run "rotacion_con_temas_propios_del_nodo" {
  command = plan

  assert {
    condition     = strcontains(aws_iot_topic_rule.ingest.sql, "topic(3) = 'csr'")
    error_message = "La regla de ingesta debe encaminar la CSR (ADR-0028)."
  }

  assert {
    condition = contains(
      flatten([for s in jsondecode(aws_iot_policy.node.policy).Statement : s.Resource if contains(s.Action, "iot:Subscribe")]),
      "arn:aws:iot:us-east-1:111111111111:topicfilter/tesis-spazia/prod/v1/$${iot:Connection.Thing.ThingName}/cert/issued"
    )
    error_message = "El nodo recibe su certificado emitido solo en su propio tema (INV-06)."
  }

  assert {
    condition = alltrue([
      for r in flatten([for s in jsondecode(aws_iot_policy.node.policy).Statement : s.Resource if contains(s.Action, "iot:Receive")]) :
      strcontains(r, "/$${iot:Connection.Thing.ThingName}/")
    ])
    error_message = "La recepción queda bajo el subárbol de la cosa propia (INV-06)."
  }
}

run "grupo_canario_y_alarma_de_cuarentena" {
  command = plan

  assert {
    condition     = aws_iot_thing_group.fleet_canary.name == "tesis-spazia-prod-fleet-canary"
    error_message = "El grupo de la etapa 1 lleva el prefijo del proyecto y el entorno (INV-12)."
  }

  assert {
    condition = (
      aws_cloudwatch_metric_alarm.node_quarantine.alarm_name == "tesis-spazia-prod-node-quarantine"
      && aws_cloudwatch_metric_alarm.node_quarantine.namespace == "Spazia/Core"
      && aws_cloudwatch_metric_alarm.node_quarantine.period == 60
      && aws_cloudwatch_metric_alarm.node_quarantine.threshold == 1
      && aws_cloudwatch_metric_alarm.node_quarantine.treat_missing_data == "notBreaching"
    )
    error_message = "La cuarentena alarma con al menos un nodo durante 1 min y no sin datos (SPEC-027 §2.5)."
  }

  assert {
    condition     = output.telegram_token_parameter_name == "/tesis-spazia/prod/telegram/token"
    error_message = "El token de Telegram se publica solo como nombre de parámetro (AA-09)."
  }
}

run "aprovisionador_separa_solo_la_politica_del_nodo" {
  command = plan

  assert {
    condition = anytrue([
      for s in data.aws_iam_policy_document.node_provisioner.statement :
      s.actions == toset(["iot:DetachPolicy"]) && !contains(s.resources, "*")
    ])
    error_message = "DetachPolicy va acotado a la política del nodo y a certificados (ADR-0028)."
  }

  assert {
    condition = anytrue([
      for s in data.aws_iam_policy_document.node_provisioner.statement :
      s.actions == toset(["iot:DetachThingPrincipal"])
      && s.resources == toset(["arn:aws:iot:us-east-1:111111111111:thing/*", "arn:aws:iot:us-east-1:111111111111:cert/*"])
    ])
    error_message = "DetachThingPrincipal solo sobre cosas y certificados de la cuenta y región."
  }
}
