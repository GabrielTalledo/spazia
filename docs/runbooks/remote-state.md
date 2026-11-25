# Operación del estado remoto de la IaC (SPEC-003 R30, R36)

Objetivo: ejecutar `plan` y `apply` de `bootstrap` y `persistent` desde el equipo del operador sobre el estado remoto, entender la deriva diaria de la CI y saber qué hacer cuando avisa. Diseño: [`../guide/infra.md`](../guide/infra.md).

**Regla fija.** Nunca `tofu destroy` en `bootstrap` ni en `persistent`: contienen el depósito del estado, los roles y los recursos con datos (`prevent_destroy`, R25 y R28). Tampoco se borran a mano objetos ni versiones del depósito.

## Marcadores
Los valores reales no se escriben en este documento ni en el chat.

| Marcador | Qué es | Dónde se obtiene |
|---|---|---|
| `<sufijo>` | Sufijo del depósito `tesis-spazia-shared-tfstate-<sufijo>` | Variable del repositorio `TF_STATE_BUCKET_SUFFIX` o archivo `*.secret.tfvars` local |
| `<región>` | Región del estado (`us-east-1`) | Variable del repositorio `AWS_REGION` |
| `<perfil-operador>` | Perfil de AWS con el que inicia sesión el operador (identidad sin límite propio, para `bootstrap`) | Configuración local de AWS |
| `<perfil-deploy>` | Perfil del rol `tesis-spazia-deploy` | Configuración local de AWS |
| `<env>` | `prod` o `test` | — |

## Antes de empezar
1. `aws sts get-caller-identity --profile <perfil> --query Arn --output text | awk -F/ '{print $2}'` muestra solo el nombre del rol o usuario, sin la cuenta; debe ser el esperado.
2. `git status` limpio en `infra/tofu/` y rama actualizada.
3. **Sin encadenar roles.** OpenTofu no puede asumir un rol a partir de una sesión de inicio de sesión del navegador (`login_session`). Ejecuta con un perfil que ya entregue las credenciales finales (`AWS_PROFILE=<perfil-operador>` o `<perfil-deploy>`), no con un bloque `assume_role` en el proveedor ni con un perfil que encadene otro.

## `bootstrap` (rara vez; perfil de operador)
```sh
cd infra/tofu/bootstrap
export AWS_PROFILE=<perfil-operador>
tofu init -backend-config="bucket=tesis-spazia-shared-tfstate-<sufijo>" -backend-config="region=<región>"
tofu plan -var-file=bootstrap.secret.tfvars -out=tfplan
```
- Lee el resumen del plan. Si aparece `must be replaced`, `destroy` o un cambio no previsto en el límite de permisos o en las confianzas OIDC, **no apliques**: registra el hallazgo y consulta.
- Si el resumen es el esperado: `tofu apply tfplan`, luego `tofu plan -detailed-exitcode -var-file=bootstrap.secret.tfvars` debe salir con 0. Borra `tfplan`.
- El archivo `bootstrap.secret.tfvars` (ignorado por Git) lleva el sufijo y los identificadores numéricos del repositorio; nunca se versiona ni se imprime.
- La migración inicial de estado local a remoto ya se hizo una vez (LOTE-F0-07); su procedimiento está en `infra/tofu/bootstrap/README.md`.

## `persistent` (perfil de despliegue)
```sh
cd infra/tofu/persistent
export AWS_PROFILE=<perfil-deploy>
tofu init -backend-config="bucket=tesis-spazia-shared-tfstate-<sufijo>" \
  -backend-config="region=<región>" -backend-config="key=persistent/<env>/terraform.tfstate"
tofu plan -var="environment=<env>" -var-file=<env>.secret.tfvars -out=tfplan
```
- Aplica solo si el plan muestra exactamente lo que se busca: `tofu apply tfplan`; después `plan -detailed-exitcode` debe dar 0. Borra `tfplan`.
- El presupuesto de la cuenta solo se lee: el límite de permisos admite `budgets:View*`. Para cambiar el monto o los avisos, el tesista lo hace en la consola y luego se copia la configuración en `budgets.tf` hasta que el plan dé 0.
- Los correos de aviso viven en `<env>.secret.tfvars` (ignorado por Git); no se leen ni se imprimen.

## Bloqueo
Cada `plan` o `apply` con bloqueo crea `<clave>.tflock` junto al estado y lo borra al terminar. Si un proceso se cortó y el bloqueo quedó, confirma primero que nadie más está operando (incluida la CI) y luego `tofu force-unlock <ID>` con el ID que muestra el error. Nunca borres un `*.tfstate` para «destrabar».

## Deriva diaria (CI)
- Qué hace: el trabajo `deriva` de `.github/workflows/infra.yml` corre cada día y a pedido (`workflow_dispatch`) en `main`. Asume por OIDC el rol de solo lectura `tesis-spazia-ci-plan` y ejecuta, en `bootstrap` y `persistent`, `tofu plan -detailed-exitcode -lock=false` (sin bloqueo porque el rol no puede escribir el `*.tflock`, y nunca aplica).
- Lectura del resultado: 0 = la nube coincide con el código; 2 = deriva, el trabajo falla con el aviso «Deriva en <conjunto>»; 1 = error (credenciales, permisos o código).

### Si avisa deriva (código 2)
1. Abre el registro del trabajo y lee el plan: qué recurso y qué atributo difieren.
2. Reprodúcelo en local con el `plan` del conjunto (secciones de arriba) para confirmar.
3. Decide la causa:
   - **Cambio hecho a mano en la consola y que no debe quedar:** vuelve al código con `tofu apply` del plan revisado (si el límite lo permite) o revierte el cambio en la consola.
   - **Cambio legítimo** (por ejemplo, el tesista ajustó el presupuesto): copia la configuración real al código en un PR; el `plan` del PR debe mostrar 0 cambios.
   - **Cambio del proveedor** (atributo nuevo o valor por defecto distinto): ajusta el código en un PR, sin aplicar a ciegas.
4. Vuelve a lanzar la deriva a mano (`workflow_dispatch`) y comprueba que sale con 0.
5. Registra la causa y la acción en la bitácora del lote o cambio.

### Si falla con código 1
Revisa en este orden: que existan los secretos `AWS_CI_PLAN_ROLE_ARN` y las variables `TF_STATE_BUCKET_SUFFIX`, `AWS_REGION`, `CI_REPOSITORY_OWNER_ID` y `CI_REPOSITORY_ID` (solo su existencia); el mensaje de `configure-aws-credentials` (confianza OIDC o `sub`); y un `AccessDenied` de lectura, que se resuelve agregando la acción de lectura que falte a `dev_read` y al límite en `bootstrap`, por PR.

## Comprobación final
`tofu plan -detailed-exitcode` sale con 0 en `bootstrap` y `persistent`, y la última ejecución de la deriva en `main` está en verde.

## Cómo deshacer
- Un `apply` equivocado: revierte el código y vuelve a aplicar con el mismo perfil.
- Un estado dañado: el depósito tiene versiones; se recupera la versión anterior del objeto `<clave>/terraform.tfstate` (se conservan al menos las 20 más recientes) con `aws s3api get-object --version-id <versión>` hacia un archivo fuera del repositorio y `tofu state push` tras revisarlo. Hazlo con el tesista al tanto y anótalo en la bitácora.
