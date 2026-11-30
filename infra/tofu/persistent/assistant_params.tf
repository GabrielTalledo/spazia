# Parámetros del asistente y de la firma de modelos (F4; ADR-0018, ADR-0021, AA-07, AA-08).
# Solo valores no secretos. La clave del proveedor (llm/api-key y llm/alt-api-key) NO es un recurso: la carga
# el tesista como SecureString y la IaC solo da lectura al rol del núcleo (environment/iam.tf).

locals {
  llm_parameters = {
    model       = { name = "${local.parameter_path}/llm/model", value = "claude-haiku-5-5", description = "Identificador del modelo del asistente" }
    api_version = { name = "${local.parameter_path}/llm/api-version", value = "2023-06-01", description = "Versión de la API del proveedor del asistente" }
    base_url    = { name = "${local.parameter_path}/llm/base-url", value = "https://api.anthropic.com", description = "URL base de la API del proveedor del asistente" }
  }

  # La copia la hace el orquestador desde el taller; sin archivo no se crea el parámetro (AA-08 entra en el lote 08).
  model_signing_key_file    = "${path.module}/../../keys/model-signing-public.pem"
  model_signing_key_present = fileexists(local.model_signing_key_file)
}

resource "aws_ssm_parameter" "llm" {
  for_each = local.llm_parameters

  name        = each.value.name
  description = each.value.description
  type        = "String"
  tier        = "Standard"
  value       = each.value.value

  tags = local.common_tags
}

# Clave pública Ed25519 que el nodo y el núcleo usan para verificar el manifiesto (INV-12); la privada nunca está aquí.
resource "aws_ssm_parameter" "model_signing_public_key" {
  count = local.model_signing_key_present ? 1 : 0

  name        = "${local.parameter_path}/model-signing/public-key"
  description = "Clave pública (PEM) con la que se comprueba la firma de los modelos"
  type        = "String"
  tier        = "Standard"
  value       = trimspace(file(local.model_signing_key_file))

  tags = local.protected_tags
}
