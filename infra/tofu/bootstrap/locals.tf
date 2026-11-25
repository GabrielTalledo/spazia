locals {
  project = "tesis-spazia"

  # Excepción declarada a tesis-spazia-<entorno>-<recurso> (06 §3, SPEC-003 R25):
  # bootstrap no pertenece a prod ni a test, porque su estado remoto y su rol de
  # la CI sirven a ambos; por eso usa «shared» como entorno.
  name_prefix = "${local.project}-shared"

  common_tags = {
    project = local.project
    env     = "shared"
  }

  # El estado guarda la descripción de toda la infraestructura: se protege.
  protected_tags = merge(local.common_tags, { "spazia:protected" = "true" })

  state_bucket_name = "${local.name_prefix}-tfstate-${var.state_bucket_suffix}"
  # El ARN se arma desde el nombre para que la política sea conocida en el plan.
  state_bucket_arn = "arn:aws:s3:::${local.state_bucket_name}"

  # Formato numérico de sub para repositorios creados desde el 2026-07-15 (06
  # apoyo paso 15, R-M24): repo:<dueño>@<id>/<repo>@<id>. [SUPUESTO] el sufijo
  # de un PR es «:pull_request»; se confirma con la primera ejecución (T8).
  ci_subject_prefix = format(
    "repo:%s@%s/%s@%s",
    split("/", var.ci_repository)[0], var.ci_repository_owner_id,
    split("/", var.ci_repository)[1], var.ci_repository_id,
  )
}
