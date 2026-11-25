# OpenTofu · `bootstrap`

Estado remoto (almacenamiento con bloqueo) y rol de identidad federada de la CI. Se aplica una vez y rara vez cambia.

**Estado.** Aplicado el 2026-11-25 tras AA-18: límite de permisos `tesis-spazia-boundary`, políticas `tesis-spazia-deploy-policy` y `tesis-spazia-dev-read`, roles `tesis-spazia-read`, `tesis-spazia-deploy` y `tesis-spazia-ci` y el proveedor OIDC de GitHub. Falta el depósito del estado remoto (F1); mientras tanto el estado de este conjunto es local y no se versiona.

**Aplicar de nuevo** (con `AWS_PROFILE=spazia-login`): `tofu init`, `tofu plan -var state_bucket_suffix=<6 a 12 caracteres> -var ci_repository=<propietario/nombre>` y `tofu apply`.
