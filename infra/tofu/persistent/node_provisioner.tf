# Aprovisionador de nodos (FE-52, RNF-12, ADR-0014): única identidad con permisos de creación en IoT.
# El rol del núcleo solo puede invocarlo (environment/iam.tf); aquí viven CreateThing, la emisión del
# certificado desde la CSR y los vínculos con la política del nodo, y desde F5 la rotación (ADR-0028:
# rotate_issue y detach). Fuera de la VPC y sin estado.

locals {
  node_provisioner_function = "${local.name_prefix}-node-provisioner"
}

data "archive_file" "node_provisioner" {
  type        = "zip"
  source_dir  = "${path.module}/node_provisioner"
  excludes    = ["test_handler.py", "__pycache__"]
  output_path = "${path.module}/.terraform/node_provisioner.zip"
  # Modo fijo: el hash no debe depender del sistema de archivos de quien planifica.
  output_file_mode = "0644"
}

resource "aws_iam_role" "node_provisioner" {
  name                 = "${local.node_provisioner_function}-role"
  permissions_boundary = local.boundary_arn
  assume_role_policy   = data.aws_iam_policy_document.probe_assume.json
}

data "aws_iam_policy_document" "node_provisioner" {
  # Los things se llaman por UUID (INV-06): no admiten prefijo; el tipo y la política sí quedan acotados.
  statement {
    sid       = "RegisterNodeThing"
    actions   = ["iot:CreateThing", "iot:DescribeThing", "iot:AttachThingPrincipal"]
    resources = ["${local.iot_arn_base}:thing/*"]
  }

  statement {
    sid       = "UseNodeThingType"
    actions   = ["iot:CreateThing"]
    resources = [aws_iot_thing_type.node.arn]
  }

  # CreateCertificateFromCsr no admite recurso (lista cerrada de acciones sin ARN).
  statement {
    sid       = "IssueCertificate"
    actions   = ["iot:CreateCertificateFromCsr"]
    resources = ["*"]
  }

  # Vincular el certificado con la política del nodo y con el Thing; nunca otra política.
  statement {
    sid       = "AttachNodePolicy"
    actions   = ["iot:AttachPolicy"]
    resources = [aws_iot_policy.node.arn, "${local.iot_arn_base}:cert/*"]
  }

  statement {
    sid       = "AttachCertificateToThing"
    actions   = ["iot:AttachThingPrincipal"]
    resources = ["${local.iot_arn_base}:cert/*"]
  }

  # Separación tras revocar (ADR-0028 paso 6 y baja FE-53): solo la política del nodo y cosas por UUID.
  statement {
    sid       = "DetachNodePolicy"
    actions   = ["iot:DetachPolicy"]
    resources = [aws_iot_policy.node.arn, "${local.iot_arn_base}:cert/*"]
  }

  statement {
    sid       = "DetachCertificateFromThing"
    actions   = ["iot:DetachThingPrincipal"]
    resources = ["${local.iot_arn_base}:thing/*", "${local.iot_arn_base}:cert/*"]
  }

  statement {
    sid       = "WriteLogs"
    actions   = ["logs:CreateLogStream", "logs:PutLogEvents"]
    resources = ["${aws_cloudwatch_log_group.node_provisioner.arn}:*"]
  }
}

resource "aws_iam_role_policy" "node_provisioner" {
  name   = "${local.node_provisioner_function}-policy"
  role   = aws_iam_role.node_provisioner.id
  policy = data.aws_iam_policy_document.node_provisioner.json
}

resource "aws_cloudwatch_log_group" "node_provisioner" {
  name              = "/aws/lambda/${local.node_provisioner_function}"
  retention_in_days = 30
}

resource "aws_lambda_function" "node_provisioner" {
  function_name    = local.node_provisioner_function
  role             = aws_iam_role.node_provisioner.arn
  runtime          = "python3.13"
  architectures    = ["arm64"]
  handler          = "handler.lambda_handler"
  filename         = data.archive_file.node_provisioner.output_path
  source_code_hash = data.archive_file.node_provisioner.output_base64sha256
  timeout          = 15
  memory_size      = 128

  environment {
    variables = {
      THING_TYPE   = aws_iot_thing_type.node.name
      POLICY_NAME  = aws_iot_policy.node.name
      IOT_ARN_BASE = local.iot_arn_base
    }
  }

  depends_on = [aws_cloudwatch_log_group.node_provisioner, aws_iam_role_policy.node_provisioner]
}
