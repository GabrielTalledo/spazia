# OpenTofu · `bootstrap`

Estado remoto de los tres conjuntos y roles de Spazia (06 §10, D-20, SPEC-003 R25 y R36). Se aplica rara vez y siempre con `AWS_PROFILE=spazia-login`.

**Estado.** Aplicado el 2026-11-25 tras AA-18: límite de permisos `tesis-spazia-boundary`, políticas `tesis-spazia-deploy-policy` y `tesis-spazia-dev-read`, roles `tesis-spazia-read`, `tesis-spazia-deploy` y `tesis-spazia-ci` y el proveedor OIDC de GitHub. LOTE-F0-07 añade en código el depósito del estado (`state.tf`) y el *backend* S3; ambos se aplican en T3, tras AA-19 (a). Hasta entonces el estado de este conjunto es local y no se versiona.

## Depósito del estado
`tesis-spazia-shared-tfstate-<sufijo>` (`state.tf`): versiones, SSE-S3 sin KMS, bloqueo de acceso público, ACL desactivadas, política que niega todo acceso sin TLS, `prevent_destroy` y etiquetas `project`, `env=shared` y `spazia:protected=true`. Bloqueo nativo con `use_lockfile` (objeto `*.tflock` junto al estado), sin DynamoDB.

| Conjunto | Clave en el depósito |
|---|---|
| `bootstrap` | `bootstrap/terraform.tfstate` (fija en `backend.tf`) |
| `persistent` | `persistent/<env>/terraform.tfstate` |
| `environment` | `environment/<env>/terraform.tfstate` |

Inicialización habitual (el depósito y la región no se escriben en el código):
`tofu init -backend-config="bucket=tesis-spazia-shared-tfstate-<sufijo>" -backend-config="region=us-east-1"` y, en `persistent` y `environment`, además `-backend-config="key=<conjunto>/<env>/terraform.tfstate"`.

## Paso de local a `s3` (una sola vez, T3)
`backend.tf` ya declara `s3`, pero el depósito no existe hasta el primer `apply`. Se crea con el estado local y luego se migra. Variables: `-var state_bucket_suffix=<6 a 12 caracteres> -var ci_repository=<propietario/nombre> -var ci_repository_owner_id=<número> -var ci_repository_id=<número>`.

0. **Comprobaciones previas.** (a) Los ID numéricos del `sub` (R37) son públicos: `gh api repos/<propietario/nombre> --jq .owner.id,.id` debe dar, en ese orden, los valores de `ci_repository_owner_id` y `ci_repository_id`; un ID errado se aplica sin error y deja a la CI sin acceso. (b) La identidad que aplica no tiene límite propio: `AWS_PROFILE=spazia-login aws iam get-user --query "User.PermissionsBoundary == null"` debe dar `true` (solo el booleano, sin ARN). Si algo no coincide, detente.
1. **Copia fuera de RAIZ.** Copia `terraform.tfstate` a una carpeta del usuario fuera del repositorio (nunca dentro de RAIZ ni en el chat).
2. **Backend local temporal.** Crea `local_override.tf` con `terraform { backend "local" {} }` (Git lo ignora por `*_override.tf`) y ejecuta `tofu init -reconfigure`.
3. **Crear el depósito.** `tofu plan -out=bootstrap.tfplan` debe resumir exactamente «Plan: 11 to add, 2 to change, 0 to destroy» (CALCULADO: 6 del depósito; política, rol y 3 adjuntos de `-ci-plan`; cambios en sitio de `aws_iam_policy.boundary` y `aws_iam_role.ci`). Ante cualquier otro resumen, un `must be replaced` o un `destroy`, detente sin aplicar. Si coincide, `tofu apply bootstrap.tfplan`.
4. **Medir antes.** Anota el conteo de `tofu state list`, y `serial` y `lineage` de `terraform.tfstate` (por ejemplo, `python -c "import json;d=json.load(open('terraform.tfstate'));print(d['serial'],d['lineage'])"`).
5. **Migrar.** Borra `local_override.tf` y ejecuta `tofu init -migrate-state -backend-config="bucket=..." -backend-config="region=us-east-1"`; responde «yes» a copiar el estado.
6. **Medir después.** Desde el depósito: `tofu state list` (mismo conteo) y `tofu state pull` (`serial` y `lineage` **iguales** a los del paso 4). Si difieren, detente, no borres nada y registra una «Decisión:» en la bitácora antes de seguir.
7. **Versión en S3.** `aws s3api list-object-versions --bucket <depósito> --prefix bootstrap/terraform.tfstate --query "length(Versions)"` debe dar 1 o más.
8. **Sin deriva.** `tofu plan -detailed-exitcode` debe salir con 0.
9. **Retirar la copia local.** Solo si 6 a 8 se cumplen: borra `terraform.tfstate` y `terraform.tfstate.backup` de esta carpeta y, después, la copia del paso 1. Si algo falla, no borres nada: el estado local y la copia permiten volver con `tofu init -migrate-state` hacia `local`. Para revertir un cambio de IAM (límite, confianza, `-ci-plan`), revierte el código y aplica de nuevo con `spazia-login`; AWS conserva la versión anterior del límite como versión no predeterminada.

Anota en la bitácora del lote los comandos y los valores de 4, 6, 7 y 8 (sin el ARN de la cuenta).

## Pruebas
`tofu init -backend=false && tofu validate && tofu test`: `tests/state.tftest.hcl` usa un proveedor simulado (sin llamadas a AWS) y afirma nombre, etiquetas, versiones, SSE, bloqueo público, TLS, `prevent_destroy` y el *backend* S3 parcial con `use_lockfile` en los tres conjuntos. `tests/iam.tftest.hcl` afirma el límite (negaciones sobre el depósito real, `s3:DeleteObject` solo en `*.tfstate`, roles base protegidos, `iam:SimulatePrincipalPolicy`, tamaño ≤ 6144), el `sub` numérico de ambos roles de la CI y que `tesis-spazia-ci-plan` es de solo lectura.

## Secretos de la CI en GitHub
Ambos contienen el ARN de `tesis-spazia-ci` (salida `role_arns.ci`); se cargan con `tofu output -json role_arns | ... | gh secret set <nombre>` sin imprimir el valor. `AWS_CI_ROLE_ARN` lo usan los flujos de `main` que aplican la IaC; `AWS_CI_DEPLOY_ROLE_ARN`, el despliegue del núcleo y la web (`deploy.yml`). `AWS_CI_PLAN_ROLE_ARN` apunta a `tesis-spazia-ci-plan`.
