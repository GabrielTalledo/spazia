# Pruebas de IoT de prod (SPEC-007 R1 a R3; INV-06, VI-04) con proveedor simulado:
# no llaman a AWS. La prueba en vivo de la política es de LOTE-F1-04.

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

# Valores simulados con forma válida; distinguen la cola de ingesta de la DLQ.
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

run "r1_tipo_de_cosa_y_politica_por_nombre_de_cosa" {
  command = plan

  assert {
    condition     = aws_iot_thing_type.node.name == "tesis-spazia-prod-node"
    error_message = "El tipo de cosa debe llamarse tesis-spazia-prod-node."
  }

  # Ningún recurso es «*» y todos los de tópico o cliente llevan la variable del nombre de la cosa.
  assert {
    condition = alltrue(flatten([
      for s in jsondecode(aws_iot_policy.node.policy).Statement :
      [for r in s.Resource : r != "*" && !startswith(r, "*") && strcontains(r, "$${iot:Connection.Thing.ThingName}")]
    ]))
    error_message = "Cada recurso de la política debe estar acotado por el nombre de la cosa conectada (INV-06)."
  }

  assert {
    condition = (
      length([for s in jsondecode(aws_iot_policy.node.policy).Statement : s if contains(s.Action, "iot:Connect")]) == 1 &&
      alltrue([for s in jsondecode(aws_iot_policy.node.policy).Statement : !contains(s.Action, "iot:*")])
    )
    error_message = "Debe haber una sola sentencia de conexión y ninguna acción comodín."
  }

  # ADR-0024 R2: la política concede la ingesta con un solo filtro bajo la cosa propia (límite
  # de 2048 caracteres) y la regla deja pasar solo los tipos del contrato.
  assert {
    condition = (
      contains(
        flatten([for s in jsondecode(aws_iot_policy.node.policy).Statement : s.Resource if contains(s.Action, "iot:Publish")]),
        "arn:aws:iot:us-east-1:111111111111:topic/$aws/rules/tesis_spazia_prod_ingest/v1/$${iot:Connection.Thing.ThingName}/*"
      ) &&
      alltrue([
        for r in flatten([for s in jsondecode(aws_iot_policy.node.policy).Statement : s.Resource if contains(s.Action, "iot:Publish")]) :
        strcontains(r, "$${iot:Connection.Thing.ThingName}")
      ]) &&
      alltrue([
        for k in ["readings", "occupancy", "heartbeat", "event", "ack", "validation", "csr"] :
        strcontains(aws_iot_topic_rule.ingest.sql, "topic(3) = '${k}'")
      ])
    )
    error_message = "El nodo debe publicar la ingesta solo bajo su propio nombre y la regla debe encaminar solo los tipos del contrato."
  }

  assert {
    condition = contains(
      flatten([for s in jsondecode(aws_iot_policy.node.policy).Statement : s.Resource if contains(s.Action, "iot:Subscribe")]),
      "arn:aws:iot:us-east-1:111111111111:topicfilter/tesis-spazia/prod/v1/$${iot:Connection.Thing.ThingName}/commands"
    )
    error_message = "El nodo debe poder suscribirse a sus órdenes."
  }

  # IoT Core rechaza políticas de más de 2048 caracteres sin espacios (falló el primer apply).
  assert {
    condition     = length(replace(aws_iot_policy.node.policy, "/\\s/", "")) <= 2048
    error_message = "La política del nodo supera los 2048 caracteres que admite IoT Core."
  }
}

run "r2_regla_de_ingesta_con_clientid_y_dlq" {
  command = plan

  assert {
    condition     = aws_iot_topic_rule.ingest.name == "tesis_spazia_prod_ingest" && aws_iot_topic_rule.ingest.sql_version == "2016-03-23"
    error_message = "La regla debe llamarse tesis_spazia_prod_ingest y usar SQL 2016-03-23."
  }

  assert {
    condition     = strcontains(aws_iot_topic_rule.ingest.sql, "WHERE clientid() = topic(2)") && strcontains(aws_iot_topic_rule.ingest.sql, "FROM 'v1/+/+'")
    error_message = "La regla debe filtrar por clientid() = topic(2) sobre v1/+/+ (INV-06)."
  }

  assert {
    condition     = one(aws_iot_topic_rule.ingest.sqs).queue_url == aws_sqs_queue.ingest.url
    error_message = "La regla debe enviar a la cola de ingesta."
  }

  assert {
    condition     = one(one(aws_iot_topic_rule.ingest.error_action).sqs).queue_url == aws_sqs_queue.ingest_dlq.url
    error_message = "La acción de error de la regla debe enviar a la DLQ (VI-04)."
  }
}

run "r3_regla_de_presencia_con_dlq" {
  command = plan

  assert {
    condition     = strcontains(aws_iot_topic_rule.presence.sql, "$aws/events/presence/+/+")
    error_message = "La regla de presencia debe leer los eventos de conexión y desconexión del ciclo de vida."
  }

  assert {
    condition     = one(aws_iot_topic_rule.presence.sqs).queue_url == aws_sqs_queue.ingest.url
    error_message = "La presencia debe ir a la cola de ingesta."
  }

  assert {
    condition     = one(one(aws_iot_topic_rule.presence.error_action).sqs).queue_url == aws_sqs_queue.ingest_dlq.url
    error_message = "La acción de error de la presencia debe enviar a la DLQ."
  }
}

run "rol_de_las_reglas_solo_envia_a_las_colas" {
  command = plan

  assert {
    condition = (
      jsondecode(aws_iam_role_policy.iot_rules_send.policy).Statement[0].Action == ["sqs:SendMessage"] &&
      toset(jsondecode(aws_iam_role_policy.iot_rules_send.policy).Statement[0].Resource) == toset([aws_sqs_queue.ingest.arn, aws_sqs_queue.ingest_dlq.arn])
    )
    error_message = "El rol de las reglas solo puede enviar mensajes a la cola de ingesta y a la DLQ."
  }

  assert {
    condition     = jsondecode(aws_iam_role.iot_rules.assume_role_policy).Statement[0].Principal.Service == "iot.amazonaws.com"
    error_message = "El rol de las reglas debe asumirlo solo IoT."
  }
}

run "aprovisionador_de_nodos_acotado" {
  command = plan

  assert {
    condition     = aws_lambda_function.node_provisioner.function_name == "tesis-spazia-prod-node-provisioner"
    error_message = "El aprovisionador lleva el prefijo tesis-spazia (FE-52, ADR-0014)."
  }

  assert {
    condition = alltrue([
      for s in data.aws_iam_policy_document.node_provisioner.statement :
      s.sid == "IssueCertificate" || !contains(s.resources, "*")
    ])
    error_message = "Solo CreateCertificateFromCsr (no admite recurso) puede llevar comodín total."
  }

  assert {
    condition = alltrue([
      for s in data.aws_iam_policy_document.node_provisioner.statement :
      alltrue([for a in s.actions : !endswith(a, "*") && !startswith(a, "iam:") && !startswith(a, "iot:Delete") && !startswith(a, "iot:Update")])
    ])
    error_message = "Sin comodines de acción, sin IAM y sin borrar ni actualizar en IoT."
  }
}
