# Clave maestra que cifra en reposo los secretos de webhook (SPEC-022 R16, ADR-0021; SecretCipher, AES-256-GCM):
# 32 bytes en base64, como el SHA-256 de 64 caracteres aleatorios efímeros (los 32 bytes usan todo el rango),
# escritos solo-escritura para que no entren al estado, al plan ni al chat. La lee el rol del núcleo con
# ReadEnvironmentParameters. Sin rotación: no hay recifrado, así que cambiarla dejaría ilegibles los secretos
# ya guardados; por eso value_wo_version es fija.
ephemeral "random_password" "webhook_kek" {
  length  = 64
  special = false
}

resource "aws_ssm_parameter" "webhook_kek" {
  name        = "${local.parameter_path}/integration/webhook-kek"
  description = "Clave maestra de los secretos de webhook, 32 bytes en base64 (solo escritura)"
  type        = "SecureString"
  tier        = "Standard"

  value_wo         = base64sha256(ephemeral.random_password.webhook_kek.result)
  value_wo_version = 1

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}
