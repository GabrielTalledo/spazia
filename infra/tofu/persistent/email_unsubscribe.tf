# Claves HMAC de la baja en un clic (DPR-032, ADR-0020, AA-06): una SecureString por kid bajo
# <parameter_path>/email/unsubscribe-hmac/<kid>, generada como valor efímero y escrita solo-escritura, de modo que
# no entra al estado ni al chat. Rotar = agregar un kid al final de unsubscribe_hmac_kids (el último es el activo y
# debe coincidir con mail_unsubscribe_active_kid del entorno) y retirar el viejo cuando venzan sus enlaces.
locals {
  unsubscribe_hmac_prefix = "${local.parameter_path}/email/unsubscribe-hmac"
}

ephemeral "random_password" "unsubscribe_hmac" {
  for_each = toset(var.unsubscribe_hmac_kids)

  length  = 64
  special = false
}

resource "aws_ssm_parameter" "unsubscribe_hmac" {
  for_each = toset(var.unsubscribe_hmac_kids)

  name        = "${local.unsubscribe_hmac_prefix}/${each.key}"
  description = "Clave HMAC de los enlaces de baja de correo (solo escritura)"
  type        = "SecureString"
  tier        = "Standard"

  value_wo         = ephemeral.random_password.unsubscribe_hmac[each.key].result
  value_wo_version = 1

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}
