# Conjunto bootstrap (06 §10, D-20), acción del tesista AA-18.
# Crea el límite de permisos, las políticas y los tres roles de Spazia, y el
# proveedor de identidad federada de la CI. El depósito del estado remoto sigue
# previsto para F1; mientras tanto el estado de este conjunto es local y no se
# versiona (*.tfstate está en .gitignore).

data "aws_caller_identity" "actual" {}

data "aws_iam_user" "operador" {
  user_name = var.operator_user_name
}

locals {
  account_id   = data.aws_caller_identity.actual.account_id
  boundary_arn = aws_iam_policy.boundary.arn
  # Solo una identidad concreta puede asumir los roles de lectura y despliegue.
  operator_arn = data.aws_iam_user.operador.arn
}

# --- Políticas (propuesta de 06A paso 6, ahora en código) --------------------

resource "aws_iam_policy" "boundary" {
  name        = "tesis-spazia-boundary"
  description = "Límite de permisos de los roles de Spazia: fija el máximo y no concede nada por sí mismo."
  policy      = templatefile("${path.module}/policies/boundary.json.tftpl", { account_id = local.account_id })
}

resource "aws_iam_policy" "deploy" {
  name        = "tesis-spazia-deploy-policy"
  description = "Permisos del rol de despliegue; el límite aplica las negaciones."
  policy      = templatefile("${path.module}/policies/deploy.json.tftpl", { account_id = local.account_id })
}

resource "aws_iam_policy" "dev_read" {
  name        = "tesis-spazia-dev-read"
  description = "Lectura operativa sin secretos; complementa a ViewOnlyAccess."
  policy      = templatefile("${path.module}/policies/dev_read.json.tftpl", { account_id = local.account_id })
}

# --- Roles -------------------------------------------------------------------

data "aws_iam_policy_document" "confianza_operador" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "AWS"
      identifiers = [local.operator_arn]
    }
  }
}

resource "aws_iam_role" "read" {
  name                 = "tesis-spazia-read"
  description          = "Lectura para agentes y el servidor MCP aws; sin secretos."
  assume_role_policy   = data.aws_iam_policy_document.confianza_operador.json
  permissions_boundary = local.boundary_arn
  max_session_duration = 3600
}

resource "aws_iam_role_policy_attachment" "read_view_only" {
  role       = aws_iam_role.read.name
  policy_arn = "arn:aws:iam::aws:policy/job-function/ViewOnlyAccess"
}

resource "aws_iam_role_policy_attachment" "read_dev_read" {
  role       = aws_iam_role.read.name
  policy_arn = aws_iam_policy.dev_read.arn
}

resource "aws_iam_role" "deploy" {
  name                 = "tesis-spazia-deploy"
  description          = "Despliegue de recursos de Spazia en us-east-1; nunca usuarios ni borrado de datos protegidos."
  assume_role_policy   = data.aws_iam_policy_document.confianza_operador.json
  permissions_boundary = local.boundary_arn
  max_session_duration = 3600
}

resource "aws_iam_role_policy_attachment" "deploy" {
  role       = aws_iam_role.deploy.name
  policy_arn = aws_iam_policy.deploy.arn
}

# --- Identidad federada de la CI --------------------------------------------

resource "aws_iam_openid_connect_provider" "github" {
  url            = "https://token.actions.githubusercontent.com"
  client_id_list = ["sts.amazonaws.com"]
}

data "aws_iam_policy_document" "confianza_ci" {
  statement {
    actions = ["sts:AssumeRoleWithWebIdentity"]
    principals {
      type        = "Federated"
      identifiers = [aws_iam_openid_connect_provider.github.arn]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:aud"
      values   = ["sts.amazonaws.com"]
    }
    condition {
      test     = "StringEquals"
      variable = "token.actions.githubusercontent.com:sub"
      values   = [for ref in var.ci_allowed_refs : "repo:${var.ci_repository}:ref:${ref}"]
    }
  }
}

resource "aws_iam_role" "ci" {
  name                 = "tesis-spazia-ci"
  description          = "Rol de la CI de GitHub Actions por identidad federada, acotado al repositorio y a las ramas permitidas."
  assume_role_policy   = data.aws_iam_policy_document.confianza_ci.json
  permissions_boundary = local.boundary_arn
  max_session_duration = 3600
}

resource "aws_iam_role_policy_attachment" "ci" {
  role       = aws_iam_role.ci.name
  policy_arn = aws_iam_policy.deploy.arn
}
