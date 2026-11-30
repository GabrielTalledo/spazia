# Contraseñas de los roles de la base (SPEC-007 R36, ADR-0009; SD-12, Constitución 12). Se generan
# como valores efímeros y se escriben con valor de solo escritura: no entran al estado ni las ve
# una persona. La instancia las lee al arrancar y fija sus verificadores SCRAM. Rotar = subir
# db_role_password_version y abrir una ventana con db_bootstrap = "always" en environment.
ephemeral "random_password" "db_role" {
  for_each = toset(["owner", "app"])

  length  = 40
  special = false
}

# Cambiar la descripción reenvía el valor y rotaría el secreto: se deja como está.
resource "aws_ssm_parameter" "db_role_password" {
  for_each = {
    owner = local.parameters.db_owner_password
    app   = local.parameters.db_app_password
  }

  name        = each.value
  description = "Contraseña del rol ${each.key == "owner" ? "spazia_owner" : "spazia_app"} de la base (solo escritura; ADR-0009)"
  type        = "SecureString"
  tier        = "Standard"

  value_wo         = ephemeral.random_password.db_role[each.key].result
  value_wo_version = var.db_role_password_version

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}
