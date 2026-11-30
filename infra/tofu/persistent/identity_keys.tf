# Claves de identidad del núcleo (SPEC-003 §2.11; SD-12, Constitución 12): AES-256 de los secretos TOTP
# y HMAC de la cookie de ingreso, de 32 bytes en base64 (32 caracteres alfanuméricos codificados). Se
# generan como valores efímeros y se escriben solo-escritura: no entran al estado. Sin ellas cada proceso
# usaría una clave efímera y el TOTP emitido por una orden operativa no se descifraría en el núcleo.
# Rotar = subir identity_key_version (invalida los TOTP inscritos y las cookies de ingreso en curso).
ephemeral "random_password" "identity_key" {
  for_each = toset(["totp-key", "state-key"])

  length  = 32
  special = false
}

# Cambiar la descripción reenvía el valor y rotaría el secreto: se deja como está.
resource "aws_ssm_parameter" "identity_key" {
  for_each = toset(["totp-key", "state-key"])

  name        = "${local.parameter_path}/identity/${each.key}"
  description = "Clave de 32 bytes en base64 del módulo identity (solo escritura)"
  type        = "SecureString"
  tier        = "Standard"

  value_wo         = base64encode(ephemeral.random_password.identity_key[each.key].result)
  value_wo_version = var.identity_key_version

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}
