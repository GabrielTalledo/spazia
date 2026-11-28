# OpenTofu · `persistent`

Recursos con datos o con vida propia que sobreviven al entorno: IoT Core (tipos, políticas y regla), colas con
retención, depósitos, registro de imágenes, parámetros, dominio y certificados. Los recursos con datos llevan la
etiqueta `spazia:protected=true`.

**Estado.** Estructura de F0 (variables, nombres, proveedor en us-east-1 para el certificado de la CDN y recursos previstos en `main.tf`); los recursos se escriben en F1. Desde LOTE-F0-07 gestiona el presupuesto de la cuenta (`budgets.tf`).

## Presupuesto de la cuenta (SPEC-003 R31, DLT-020)

El presupuesto mensual lo creó el tesista en AA-01; `budgets.tf` lo adopta con un bloque `import` (con `for_each`, solo en `prod`) y copia su configuración y sus tres avisos reales para que el plan no cambie nada. Tiene `prevent_destroy` e ignora las etiquetas: el límite de permisos solo admite `budgets:View*`, así que cualquier cambio fallaría por diseño. Para cambiar el monto o los avisos, el tesista lo hace en la consola y luego se copia aquí.

Los correos de los avisos son datos personales: viven en `prod.secret.tfvars` (ignorado por Git, lo escribe el tesista) o en el secreto de GitHub `TF_VAR_BUDGET_NOTIFICATION_EMAILS`. Nadie los lee ni los imprime.

## Inicializar y planificar

```sh
tofu init -backend-config="bucket=tesis-spazia-shared-tfstate-<sufijo>" \
  -backend-config="region=us-east-1" -backend-config="key=persistent/prod/terraform.tfstate"
tofu plan -var="environment=prod" -var-file=prod.secret.tfvars -out=tfplan
```

Con el perfil del rol `tesis-spazia-deploy`. La primera vez el plan debe decir «1 to import, 0 to add, 0 to change, 0 to destroy»; se aplica ese plan (`tofu apply tfplan`, solo escribe el estado) y un segundo `plan -detailed-exitcode` debe dar 0. Si el plan muestra cualquier alta, cambio o baja, no se aplica. Borra `tfplan` al terminar.

## Pruebas

`tofu init -backend=false && tofu validate && tofu test`: `tests/budgets.tftest.hcl` usa un proveedor simulado (sin llamadas a AWS) y afirma la condición `prod` (0 instancias en `test`), los tres avisos, `prevent_destroy`, el `import` con `for_each`, la variable sensible y su validación, y los valores por defecto de `domain_name` (`null`) y `probe_interval_minutes` (1). `tofu test` no admite `import`, por eso las pruebas fijan `adopt_account_budget = false`.

## Contenido (SPEC-007 R1 a R12)

IoT (reglas y politica por nodo), colas, depositos, ECR, parametros, sonda con su tema y alarmas. Todo rol lleva el limite `tesis-spazia-boundary`. Pruebas: `tofu test` y `pytest probe`.

## Contraseñas de los roles de la base (SPEC-007 R36, ADR-0009)
`db_passwords.tf` genera dos contraseñas efímeras (40 alfanuméricos) y las guarda como `SecureString` en `/tesis-spazia/<env>/db/owner-password` y `/app-password` con `value_wo`; no entran al estado. Requiere OpenTofu >= 1.11. Para rotarlas: subir `db_role_password_version` y abrir una ventana con `db_bootstrap=always` en `environment`. `/db/connection` ya no se carga a mano.

## Clave maestra de webhooks (SPEC-022 R16)
`webhook_kek.tf` crea `/tesis-spazia/<env>/integration/webhook-kek` (`SecureString`, 32 bytes en base64, efímera y de solo escritura, `spazia:protected`). La lee el rol del núcleo con su permiso sobre los parámetros del entorno. No se rota: la aplicación no recifra los secretos guardados.
