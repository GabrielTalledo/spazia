# IoT Core de prod (SPEC-007 R1 a R3; INV-06, VI-04, SD-12, D-12). Los certificados y
# las cosas los aprovisiona LOTE-F1-04; aquí solo el tipo, la política común y las
# reglas de ingesta y presencia hacia la cola, con la cola de fallidos como acción
# de error. El nodo no decide su ámbito: el nombre de la cosa conectada lo fija.

data "aws_region" "current" {}

locals {
  iot_arn_base = "arn:${data.aws_partition.current.partition}:iot:${data.aws_region.current.region}:${data.aws_caller_identity.current.account_id}"

  # Tópicos propios del nodo, siempre bajo el nombre de la cosa conectada (INV-06).
  node_publish_topics = concat(
    [for k in local.ingest_kinds : "$aws/rules/${local.names.iot_rule}/v1/${local.thing_name_var}/${k}"],
    [
      "${local.topic_prefix}/${local.thing_name_var}/snapshots/*",
      "$aws/things/${local.thing_name_var}/shadow/name/config/update",
      "$aws/things/${local.thing_name_var}/shadow/name/config/get",
      "$aws/things/${local.thing_name_var}/jobs/get",
      "$aws/things/${local.thing_name_var}/jobs/start-next",
      "$aws/things/${local.thing_name_var}/jobs/*/get",
      "$aws/things/${local.thing_name_var}/jobs/*/update",
    ],
  )

  node_subscribe_topics = [
    "${local.topic_prefix}/${local.thing_name_var}/commands",
    "$aws/things/${local.thing_name_var}/shadow/name/config/update/accepted",
    "$aws/things/${local.thing_name_var}/shadow/name/config/update/rejected",
    "$aws/things/${local.thing_name_var}/shadow/name/config/update/delta",
    "$aws/things/${local.thing_name_var}/shadow/name/config/get/accepted",
    "$aws/things/${local.thing_name_var}/shadow/name/config/get/rejected",
    "$aws/things/${local.thing_name_var}/jobs/notify-next",
    "$aws/things/${local.thing_name_var}/jobs/get/accepted",
    "$aws/things/${local.thing_name_var}/jobs/get/rejected",
    "$aws/things/${local.thing_name_var}/jobs/start-next/accepted",
    "$aws/things/${local.thing_name_var}/jobs/start-next/rejected",
    "$aws/things/${local.thing_name_var}/jobs/*/get/accepted",
    "$aws/things/${local.thing_name_var}/jobs/*/get/rejected",
    "$aws/things/${local.thing_name_var}/jobs/*/update/accepted",
    "$aws/things/${local.thing_name_var}/jobs/*/update/rejected",
  ]

  # Ingesta: el nodo y el tipo salen del tópico, nunca del cuerpo (INV-06).
  ingest_sql   = "SELECT *, topic(2) AS node_id, topic(3) AS kind, timestamp() AS received_at FROM 'v1/+/+' WHERE clientid() = topic(2)"
  presence_sql = "SELECT *, topic(5) AS node_id, 'presence' AS kind, topic(4) AS presence_event, timestamp() AS received_at FROM '$aws/events/presence/+/+'"
}

resource "aws_iot_thing_type" "node" {
  name = local.names.iot_thing_type

  properties {
    description = "Nodo de borde de Spazia (RNF-12)"
  }

  tags = local.common_tags
}

# Cliente = cosa; ningún recurso es «*» (SPEC-007 R1, INV-06).
resource "aws_iot_policy" "node" {
  name = local.names.iot_policy

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [
      {
        Sid      = "ConnectAsOwnThing"
        Effect   = "Allow"
        Action   = ["iot:Connect"]
        Resource = ["${local.iot_arn_base}:client/${local.thing_name_var}"]
      },
      {
        Sid      = "PublishOwnTopics"
        Effect   = "Allow"
        Action   = ["iot:Publish"]
        Resource = [for t in local.node_publish_topics : "${local.iot_arn_base}:topic/${t}"]
      },
      {
        Sid      = "SubscribeOwnTopics"
        Effect   = "Allow"
        Action   = ["iot:Subscribe"]
        Resource = [for t in local.node_subscribe_topics : "${local.iot_arn_base}:topicfilter/${t}"]
      },
      {
        Sid      = "ReceiveOwnTopics"
        Effect   = "Allow"
        Action   = ["iot:Receive"]
        Resource = [for t in local.node_subscribe_topics : "${local.iot_arn_base}:topic/${t}"]
      },
    ]
  })
}

# Rol de las reglas: solo envía a las dos colas (mínimo privilegio).
resource "aws_iam_role" "iot_rules" {
  name                 = local.names.iot_rules_role
  permissions_boundary = local.boundary_arn

  assume_role_policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect    = "Allow"
      Principal = { Service = "iot.amazonaws.com" }
      Action    = "sts:AssumeRole"
      Condition = {
        StringEquals = { "aws:SourceAccount" = data.aws_caller_identity.current.account_id }
      }
    }]
  })

  tags = local.common_tags
}

resource "aws_iam_role_policy" "iot_rules_send" {
  name = "send-to-ingest-queues"
  role = aws_iam_role.iot_rules.id

  policy = jsonencode({
    Version = "2012-10-17"
    Statement = [{
      Effect   = "Allow"
      Action   = ["sqs:SendMessage"]
      Resource = [aws_sqs_queue.ingest.arn, aws_sqs_queue.ingest_dlq.arn]
    }]
  })
}

# Basic Ingest hacia la cola de ingesta; si la regla falla, el mensaje va a la DLQ
# (SPEC-007 R2, VI-04).
resource "aws_iot_topic_rule" "ingest" {
  name        = local.names.iot_rule
  description = "Ingesta de los nodos hacia la cola (INV-06: clientid() = topic(2))"
  enabled     = true
  sql         = local.ingest_sql
  sql_version = "2016-03-23"

  sqs {
    queue_url  = aws_sqs_queue.ingest.url
    role_arn   = aws_iam_role.iot_rules.arn
    use_base64 = false
  }

  error_action {
    sqs {
      queue_url  = aws_sqs_queue.ingest_dlq.url
      role_arn   = aws_iam_role.iot_rules.arn
      use_base64 = false
    }
  }

  tags = local.common_tags
}

# Presencia (conexión y desconexión del ciclo de vida) hacia la misma cola (R3).
resource "aws_iot_topic_rule" "presence" {
  name        = local.names.iot_presence
  description = "Eventos de conexión y desconexión de los nodos hacia la cola"
  enabled     = true
  sql         = local.presence_sql
  sql_version = "2016-03-23"

  sqs {
    queue_url  = aws_sqs_queue.ingest.url
    role_arn   = aws_iam_role.iot_rules.arn
    use_base64 = false
  }

  error_action {
    sqs {
      queue_url  = aws_sqs_queue.ingest_dlq.url
      role_arn   = aws_iam_role.iot_rules.arn
      use_base64 = false
    }
  }

  tags = local.common_tags
}
