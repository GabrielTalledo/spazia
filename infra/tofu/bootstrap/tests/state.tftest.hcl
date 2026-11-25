# Pruebas del depósito del estado y del backend (SPEC-003 R25, R36) con proveedor
# simulado: no llaman a AWS. prevent_destroy y el backend no son atributos del
# plan, así que se comprueban sobre el texto de la configuración.

# Valores simulados con forma válida para que el proveedor acepte los ARN y la
# confianza de los roles (main.tf); no son datos de la cuenta.
mock_provider "aws" {
  mock_data "aws_caller_identity" {
    defaults = { account_id = "111111111111" }
  }
  mock_data "aws_iam_user" {
    defaults = { arn = "arn:aws:iam::111111111111:user/operador" }
  }
  mock_data "aws_iam_policy_document" {
    defaults = { json = "{\"Version\":\"2012-10-17\",\"Statement\":[]}" }
  }
  mock_resource "aws_iam_policy" {
    defaults = { arn = "arn:aws:iam::111111111111:policy/simulada" }
  }
  mock_resource "aws_iam_role" {
    defaults = { arn = "arn:aws:iam::111111111111:role/simulado" }
  }
  mock_resource "aws_iam_openid_connect_provider" {
    defaults = { arn = "arn:aws:iam::111111111111:oidc-provider/token.actions.githubusercontent.com" }
  }
}

variables {
  state_bucket_suffix    = "abc123"
  ci_repository          = "propietario/repositorio"
  ci_repository_owner_id = "1234"
  ci_repository_id       = "5678"
}

run "deposito_del_estado" {
  command = plan

  assert {
    condition     = aws_s3_bucket.state.bucket == "tesis-spazia-shared-tfstate-abc123"
    error_message = "El depósito debe llamarse tesis-spazia-shared-tfstate-<sufijo> (R25)."
  }

  assert {
    condition = (
      aws_s3_bucket.state.tags["project"] == "tesis-spazia" &&
      aws_s3_bucket.state.tags["env"] == "shared" &&
      aws_s3_bucket.state.tags["spazia:protected"] == "true"
    )
    error_message = "El depósito debe llevar project, env=shared y spazia:protected=true (R25)."
  }

  assert {
    condition     = aws_s3_bucket_versioning.state.versioning_configuration[0].status == "Enabled"
    error_message = "El depósito del estado debe tener versiones (R36)."
  }

  assert {
    condition     = one(one(aws_s3_bucket_server_side_encryption_configuration.state.rule).apply_server_side_encryption_by_default).sse_algorithm == "AES256"
    error_message = "El depósito del estado debe cifrarse con SSE-S3 (R36)."
  }

  assert {
    condition = (
      aws_s3_bucket_public_access_block.state.block_public_acls &&
      aws_s3_bucket_public_access_block.state.block_public_policy &&
      aws_s3_bucket_public_access_block.state.ignore_public_acls &&
      aws_s3_bucket_public_access_block.state.restrict_public_buckets
    )
    error_message = "Las cuatro protecciones de acceso público deben estar activas (R36)."
  }

  assert {
    condition     = one(aws_s3_bucket_ownership_controls.state.rule).object_ownership == "BucketOwnerEnforced"
    error_message = "El depósito debe desactivar las ACL (BucketOwnerEnforced)."
  }

  assert {
    condition = anytrue([
      for st in jsondecode(aws_s3_bucket_policy.state.policy).Statement :
      st.Effect == "Deny" && st.Action == "s3:*" && st.Principal == "*" &&
      st.Condition.Bool["aws:SecureTransport"] == "false" &&
      contains(st.Resource, "arn:aws:s3:::tesis-spazia-shared-tfstate-abc123") &&
      contains(st.Resource, "arn:aws:s3:::tesis-spazia-shared-tfstate-abc123/*")
    ])
    error_message = "La política debe negar todo acceso sin TLS al depósito y a sus objetos (R36)."
  }

  assert {
    condition     = output.state_bucket_arn == "arn:aws:s3:::tesis-spazia-shared-tfstate-abc123"
    error_message = "La salida state_bucket_arn debe apuntar al depósito del estado."
  }
}

run "proteccion_y_backend" {
  command = plan

  assert {
    condition     = can(regex("(?s)resource \"aws_s3_bucket\" \"state\".*lifecycle[[:space:]]*[{][[:space:]]*prevent_destroy[[:space:]]*=[[:space:]]*true", file("${path.module}/state.tf")))
    error_message = "El depósito del estado debe tener prevent_destroy = true."
  }

  assert {
    condition = alltrue([
      for f in ["${path.module}/backend.tf", "${path.module}/../persistent/backend.tf", "${path.module}/../environment/backend.tf"] :
      can(regex("backend \"s3\"", file(f))) &&
      can(regex("use_lockfile[[:space:]]*=[[:space:]]*true", file(f))) &&
      can(regex("encrypt[[:space:]]*=[[:space:]]*true", file(f))) &&
      !can(regex("dynamodb", file(f))) &&
      !can(regex("bucket[[:space:]]*=", file(f)))
    ])
    error_message = "Los tres conjuntos deben usar backend s3 parcial con use_lockfile y cifrado, sin DynamoDB ni depósito en el código (R36)."
  }

  assert {
    condition     = can(regex("key[[:space:]]*=[[:space:]]*\"bootstrap/terraform.tfstate\"", file("${path.module}/backend.tf")))
    error_message = "La clave del estado de bootstrap debe ser bootstrap/terraform.tfstate."
  }
}
