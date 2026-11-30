# Parámetros de prod (SPEC-007 R7; D-13, SD-12). La cabecera secreta del origen son
# dos valores (vigente y siguiente) generados aquí, para rotarla sin corte; vive
# cifrada en Parameter Store y, por necesidad, en el estado (cifrado y restringido,
# SPEC-003 R36). Los demás secretos de SPEC-003 §2.11 NO son recursos: los carga el
# tesista y la IaC solo conoce sus nombres (local.externally_loaded_parameter_names).

resource "random_password" "origin_verify" {
  for_each = toset(["current", "next"])

  length  = 48
  special = false
}

# Cambiar la descripción reenvía el valor y rotaría el secreto: se deja como está.
resource "aws_ssm_parameter" "origin_verify" {
  name        = local.parameters.origin_verify
  description = "Cabecera secreta de la CDN al origen: valor vigente y siguiente (D-13)"
  type        = "SecureString"
  tier        = "Standard"

  value = jsonencode({
    current = random_password.origin_verify["current"].result
    next    = random_password.origin_verify["next"].result
  })

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}

# Resúmenes de la imagen del núcleo: la CI mueve current a previous y escribe el
# nuevo (SPEC-007 R29), por lo que la IaC no pisa el valor tras crearlo.
resource "aws_ssm_parameter" "image" {
  for_each = {
    current  = local.parameters.image_current
    previous = local.parameters.image_previous
  }

  name        = each.value
  description = "Resumen (digest) de la imagen ${each.key} del núcleo; lo escribe la CI"
  type        = "String"
  tier        = "Standard"
  value       = "unset"

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
    ignore_changes  = [value]
  }
}
