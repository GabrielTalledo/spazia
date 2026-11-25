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
}
