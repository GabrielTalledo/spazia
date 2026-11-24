# Infraestructura (`infra/`)

| Carpeta | Contenido |
|---|---|
| `tofu/` | OpenTofu en tres conjuntos: `bootstrap`, `persistent` y `environment` |
| `cloud-init/` | Arranque de la instancia desde la imagen versionada |
| `node-provision/` | Guion idempotente que aprovisiona los nodos físicos |
| `local/` | Entorno de desarrollo local (servicios en contenedores) |

El estado deseado vive aquí: todo cambio hecho a mano en la nube se refleja en esta carpeta o se revierte.
Los recursos se nombran `tesis-spazia-<entorno>-<recurso>` y llevan la etiqueta `project=tesis-spazia`.
