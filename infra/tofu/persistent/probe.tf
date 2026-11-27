# Sonda sintética externa (SPEC-007 R8 a R10, D-19, INV-16). Siempre existe: con el
# entorno apagado solo emite latido (H4); su estado lo lee de R24. Vive fuera de la VPC.

locals {
  probe_state_parameter    = "${local.parameter_path}/environment/state"
  probe_failures_parameter = "${local.parameter_path}/probe/consecutive-failures"
}

data "archive_file" "probe" {
  type        = "zip"
  source_dir  = "${path.module}/probe"
  excludes    = ["test_handler.py", "__pycache__"]
  output_path = "${path.module}/.terraform/probe.zip"
  # Modo fijo: sin él el zip hereda el de la copia de trabajo (Windows 0666, Linux 0644) y el hash difiere entre equipos.
  output_file_mode = "0644"
}

# Contador de fallas consecutivas: solo la sonda cambia su valor.
resource "aws_ssm_parameter" "probe_failures" {
  name  = local.probe_failures_parameter
  type  = "String"
  value = "0"

  lifecycle {
    ignore_changes = [value]
  }
}

data "aws_iam_policy_document" "probe_assume" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["lambda.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "probe" {
  name                 = "${local.names.probe_function}-role"
  permissions_boundary = local.boundary_arn
  assume_role_policy   = data.aws_iam_policy_document.probe_assume.json
}

data "aws_iam_policy_document" "probe" {
  statement {
    sid       = "ReadStateAndCounter"
    actions   = ["ssm:GetParameter"]
    resources = [aws_ssm_parameter.probe_failures.arn, "arn:${data.aws_partition.current.partition}:ssm:${var.region}:${data.aws_caller_identity.current.account_id}:parameter${local.probe_state_parameter}"]
  }

  statement {
    sid       = "WriteCounter"
    actions   = ["ssm:PutParameter"]
    resources = [aws_ssm_parameter.probe_failures.arn]
  }

  statement {
    sid       = "MarkUnhealthy"
    actions   = ["autoscaling:SetInstanceHealth"]
    resources = ["arn:${data.aws_partition.current.partition}:autoscaling:${var.region}:${data.aws_caller_identity.current.account_id}:autoScalingGroup:*:autoScalingGroupName/${local.name_prefix}-*"]
  }

  # La API de lectura de grupos no admite recurso (lista cerrada, H3).
  statement {
    sid       = "DescribeGroups"
    actions   = ["autoscaling:DescribeAutoScalingGroups"]
    resources = ["*"]
  }

  # PutMetricData no admite recurso; se acota por espacio de nombres.
  statement {
    sid       = "PublishMetrics"
    actions   = ["cloudwatch:PutMetricData"]
    resources = ["*"]
    condition {
      test     = "StringEquals"
      variable = "cloudwatch:namespace"
      values   = ["Spazia/Probe"]
    }
  }

  statement {
    sid       = "WriteLogs"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.probe.arn}:*"]
  }
}

resource "aws_iam_role_policy" "probe" {
  name   = "${local.names.probe_function}-policy"
  role   = aws_iam_role.probe.id
  policy = data.aws_iam_policy_document.probe.json
}

resource "aws_cloudwatch_log_group" "probe" {
  name              = "/aws/lambda/${local.names.probe_function}"
  retention_in_days = 7
}

resource "aws_lambda_function" "probe" {
  function_name    = local.names.probe_function
  role             = aws_iam_role.probe.arn
  runtime          = "python3.13"
  architectures    = ["arm64"]
  handler          = "handler.lambda_handler"
  filename         = data.archive_file.probe.output_path
  source_code_hash = data.archive_file.probe.output_base64sha256
  timeout          = 20
  memory_size      = 128

  environment {
    variables = {
      STATE_PARAMETER    = local.probe_state_parameter
      FAILURES_PARAMETER = local.probe_failures_parameter
    }
  }

  depends_on = [aws_cloudwatch_log_group.probe, aws_iam_role_policy.probe]
}

resource "aws_cloudwatch_event_rule" "probe" {
  name                = "${local.names.probe_function}-schedule"
  schedule_expression = var.probe_interval_minutes == 1 ? "rate(1 minute)" : "rate(${var.probe_interval_minutes} minutes)"
}

resource "aws_cloudwatch_event_target" "probe" {
  rule = aws_cloudwatch_event_rule.probe.name
  arn  = aws_lambda_function.probe.arn
}

resource "aws_lambda_permission" "probe_schedule" {
  statement_id  = "AllowScheduleInvoke"
  action        = "lambda:InvokeFunction"
  function_name = aws_lambda_function.probe.function_name
  principal     = "events.amazonaws.com"
  source_arn    = aws_cloudwatch_event_rule.probe.arn
}
