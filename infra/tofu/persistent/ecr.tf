# Repositorio de imágenes del núcleo (SPEC-007 R6; 06 §10, OC-05). Etiquetas
# inmutables y análisis al subir; el ciclo de vida conserva image_versions_kept
# imágenes (siempre la vigente y la anterior para revertir, INV-12).

resource "aws_ecr_repository" "core" {
  name                 = local.names.core_repository
  image_tag_mutability = "IMMUTABLE"

  image_scanning_configuration {
    scan_on_push = true
  }

  encryption_configuration {
    encryption_type = "AES256"
  }

  tags = local.protected_tags

  lifecycle {
    prevent_destroy = true
  }
}

resource "aws_ecr_lifecycle_policy" "core" {
  repository = aws_ecr_repository.core.name

  policy = jsonencode({
    rules = [{
      rulePriority = 1
      description  = "Conserva las ${var.image_versions_kept} imágenes más recientes"
      selection = {
        tagStatus   = "any"
        countType   = "imageCountMoreThan"
        countNumber = var.image_versions_kept
      }
      action = { type = "expire" }
    }]
  })
}
