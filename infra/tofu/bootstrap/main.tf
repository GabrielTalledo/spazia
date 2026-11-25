# Conjunto bootstrap (06 §10, D-20). Solo estructura en F0; los recursos se
# escriben en F1 y se aplican una vez, tras la acción del tesista AA-18.
#
# Recursos previstos:
#   - Depósito del estado remoto: versiones activadas, cifrado, acceso público
#     bloqueado, bloqueo nativo por archivo de bloqueo, protección contra
#     destrucción y etiquetas local.protected_tags.
#   - Proveedor de identidad federada de la CI y rol de despliegue acotado a
#     var.ci_repository y var.ci_allowed_refs, con permisos limitados al prefijo
#     tesis-spazia-* (SD-12).
#   - Rol de solo lectura para la detección de deriva (tofu plan -detailed-exitcode).
