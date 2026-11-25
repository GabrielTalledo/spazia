# Conjunto bootstrap (06 §10, D-20), acción del tesista AA-18.
# Crea el límite de permisos, las políticas, los roles de Spazia y el proveedor
# de identidad federada de la CI (SPEC-003 R36, R37). El depósito del estado
# remoto está en state.tf (LOTE-F0-07); el límite niega borrarlo.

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
  policy = templatefile("${path.module}/policies/boundary.json.tftpl", {
    account_id       = local.account_id
    state_bucket_arn = local.state_bucket_arn
  })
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
      values   = [for ref in var.ci_allowed_refs : "${local.ci_subject_prefix}:ref:${ref}"]
    }
  }
}

# El rol de la CI ejecuta apply: solo desde las ramas permitidas, nunca desde un PR.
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

# --- Rol de solo lectura para plan en PR y la deriva diaria (R30, R37) --------
# Lee el estado sin escribirlo: el plan y la deriva corren con -lock=false, así
# que no necesita *.tflock. Un PR nunca obtiene el rol que aplica.

resource "aws_iam_policy" "ci_plan" {
  name        = "tesis-spazia-ci-plan-policy"
  description = "Lectura del estado remoto y de lo que bootstrap refresca; sin escritura."
  policy = templatefile("${path.module}/policies/ci_plan.json.tftpl", {
    account_id         = local.account_id
    state_bucket_arn   = local.state_bucket_arn
    operator_user_name = var.operator_user_name
  })
}

data "aws_iam_policy_document" "confianza_ci_plan" {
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
      values   = [for suffix in var.ci_plan_subjects : "${local.ci_subject_prefix}:${suffix}"]
    }
  }
}

resource "aws_iam_role" "ci_plan" {
  name                 = "tesis-spazia-ci-plan"
  description          = "Plan en PR y deriva diaria por identidad federada; solo lectura."
  assume_role_policy   = data.aws_iam_policy_document.confianza_ci_plan.json
  permissions_boundary = local.boundary_arn
  max_session_duration = 3600
}

resource "aws_iam_role_policy_attachment" "ci_plan_view_only" {
  role       = aws_iam_role.ci_plan.name
  policy_arn = "arn:aws:iam::aws:policy/job-function/ViewOnlyAccess"
}

# Sin dev_read: su negación de kms:Decrypt impediría refrescar los parámetros
# SecureString de persistent. Las lecturas que el plan necesita están en ci_plan,
# acotadas a tesis-spazia-* y /tesis-spazia/prod/*, con kms:Decrypt solo vía SSM
# (PARADA C del LOTE-F1-03, aprobada por el tesista).

resource "aws_iam_role_policy_attachment" "ci_plan" {
  role       = aws_iam_role.ci_plan.name
  policy_arn = aws_iam_policy.ci_plan.arn
}
