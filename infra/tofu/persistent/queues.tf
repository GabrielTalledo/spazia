# Cola de ingesta y su DLQ (SPEC-007 R4; VI-04, D-14, DLT-020). Retención de 14 días
# para que la ingesta tolere la caída del núcleo sin perder datos; con datos, por lo
# que llevan spazia:protected y prevent_destroy.

resource "aws_sqs_queue" "ingest_dlq" {
  name                      = local.names.ingest_dlq
  message_retention_seconds = local.queue_retention_seconds
  sqs_managed_sse_enabled   = true

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_sqs_queue" "ingest" {
  name                      = local.names.ingest_queue
  message_retention_seconds = local.queue_retention_seconds
  sqs_managed_sse_enabled   = true

  redrive_policy = jsonencode({
    deadLetterTargetArn = aws_sqs_queue.ingest_dlq.arn
    maxReceiveCount     = var.queue_max_receive_count
  })

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}

# Solo la cola de ingesta puede enviar a la DLQ.
resource "aws_sqs_queue_redrive_allow_policy" "ingest_dlq" {
  queue_url = aws_sqs_queue.ingest_dlq.url

  redrive_allow_policy = jsonencode({
    redrivePermission = "byQueue"
    sourceQueueArns   = [aws_sqs_queue.ingest.arn]
  })
}
