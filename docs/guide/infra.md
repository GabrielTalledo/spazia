# Infraestructura como código

**Estado.** LOTE-F0-07 «Nube de arranque»: estado remoto, roles de la CI con OIDC, deriva diaria, presupuesto adoptado y política de cabeceras de la CDN. Aplicados en AWS: `bootstrap` (depósito del estado, límite de permisos y roles) y el `import` del presupuesto en `persistent`. Solo en código: `environment` (la CDN, el dominio y la sonda llegan en F1). Código: `infra/tofu/` y `.github/workflows/infra.yml`. Especificación: SPEC-003 R25, R30, R31, R35 a R37 y §2.8 «IaC».

## 1. Qué hace
La infraestructura se divide en tres conjuntos de OpenTofu con ciclos de vida distintos (D-20):

| Conjunto | Qué contiene | Cuándo se aplica | Estado en el depósito |
|---|---|---|---|
| `bootstrap` | Depósito del estado, límite de permisos `tesis-spazia-boundary`, roles `-read`, `-deploy`, `-ci` y `-ci-plan`, proveedor OIDC de GitHub | Rara vez, por el operador | `bootstrap/terraform.tfstate` |
| `persistent` | Recursos con datos o vida propia; desde este lote, el presupuesto de la cuenta | Al cambiar recursos persistentes | `persistent/<env>/terraform.tfstate` |
| `environment` | Lo que se enciende y apaga (cómputo, CDN, cabeceras) | En cada despliegue (F1) | `environment/<env>/terraform.tfstate` |

## 2. Cómo fluye
```mermaid
flowchart LR
  subgraph GH["GitHub Actions"]
    PR["PR: fmt, validate, test<br/>y plan -lock=false"]
    DR["Deriva diaria (cron)<br/>plan -detailed-exitcode -lock=false"]
    MN["main: despliegue (F1)"]
  end
  PR -- "OIDC, sub numérico<br/>pull_request" --> CP["Rol -ci-plan<br/>solo lectura"]
  DR -- "OIDC<br/>ref:refs/heads/main" --> CP
  MN -- "OIDC<br/>ref:refs/heads/main" --> CI["Rol -ci<br/>despliegue"]
  OP["Operador local<br/>perfil de inicio de sesión"] --> S3
  CP -- "GetObject */terraform.tfstate" --> S3[("Depósito del estado<br/>versiones, SSE-S3, TLS<br/>*.tflock nativo")]
  CI --> S3
  LP["Límite de permisos"] -. "niega borrar el depósito,<br/>sus versiones y *.tfstate" .-> CI
  LP -.-> CP
```

- **Estado remoto (R36).** El depósito `tesis-spazia-shared-tfstate-<sufijo>` (`bootstrap/state.tf`) tiene versiones, cifrado SSE-S3, bloqueo de acceso público, ACL desactivadas, una política que niega todo acceso sin TLS y `prevent_destroy`. Las versiones no vigentes expiran a los 90 días, pero siempre se conservan las 20 más recientes. Los tres conjuntos declaran `backend "s3" {}` parcial con `use_lockfile = true`: el bloqueo es un objeto `*.tflock` junto al estado, sin tabla de DynamoDB. El nombre del depósito y la región se pasan con `-backend-config`; nunca se escriben en el código.
- **Primer arranque.** `bootstrap` crea el depósito que guarda su propio estado; por eso se aplica primero con estado local y luego se migra con `tofu init -migrate-state` (procedimiento en `infra/tofu/bootstrap/README.md`).
- **OIDC de la CI (R37).** La CI no tiene claves estáticas. GitHub emite un *token* OIDC cuyo `sub` usa el formato numérico (`repo:<dueño>@<id>/<repo>@<id>:...`), que el documento de apoyo de 06 (paso 15) exige para repositorios recientes como este. Dos roles: `tesis-spazia-ci` (despliegue, solo `main`) y `tesis-spazia-ci-plan` (solo lectura, `pull_request` y `main`). Los identificadores numéricos y los ARN van en variables y secretos del repositorio, no en el código.
- **Deriva (R30).** El trabajo diario de `infra.yml` corre `tofu plan -detailed-exitcode -lock=false` sobre `bootstrap` y `persistent`: código 0 = sin cambios; 2 = la nube difiere del código y el trabajo falla con un aviso; 1 = error. `-lock=false` es necesario porque el rol de solo lectura no puede escribir el `*.tflock`; no hay riesgo porque ese trabajo nunca aplica.
- **Presupuesto (R31, DLT-020).** El presupuesto mensual de la cuenta lo creó el tesista en AA-01. `persistent/budgets.tf` lo adopta con un bloque `import` (con `for_each`, solo en `prod`, porque OpenTofu no admite `count` en `import`) y copia sus tres avisos reales, de modo que el plan dice «1 to import, 0 to add, 0 to change, 0 to destroy». Los correos de aviso son datos personales: viven en un archivo `*.secret.tfvars` ignorado por Git y en un secreto de GitHub.
- **Cabeceras de la CDN (R35).** `environment/headers.tf` lee `frontend/csp/content-security-policy.json` con `jsondecode(file(...))` y declara una política de cabeceras de respuesta de CloudFront con la CSP, HSTS, `nosniff`, `Referrer-Policy`, `Permissions-Policy`, COOP y CORP de §2.6. Se enlaza solo al comportamiento por defecto (la web); la API y `/auth/*` reciben sus cabeceras del núcleo. Véase [`web.md`](web.md) § CSP.

## 3. Invariantes y controles
- **INV-13 en sentido extendido** (la instancia no guarda estado; aquí: el estado de la IaC no se pierde). Fuente primaria: R36 y D-20. El límite de permisos niega `s3:DeleteBucket`, `s3:DeleteObjectVersion`, `s3:PutBucketVersioning`, `s3:PutLifecycleConfiguration` y `s3:DeleteBucketPolicy` sobre el depósito, y `s3:DeleteObject` solo sobre `*.tfstate` (el bloqueo nativo necesita borrar `*.tflock`). Comprobado con `iam simulate-principal-policy`: 3 de 3 borrados denegados y `*.tflock` permitido (MEDIDO en el lote, T10; sin fila EV, no se cita en la monografía).
- **Rol de plan sin escalada.** `tesis-spazia-ci-plan` combina `ViewOnlyAccess`, `dev_read` y una política propia (`policies/ci_plan.json.tftpl`) que permite leer `*/terraform.tfstate` y refrescar los recursos de Spazia, y **niega** `sts:AssumeRole*` (no puede saltar a otro rol) y toda escritura (`s3:Put*`, `s3:Delete*`) sobre el depósito.
- **Recursos protegidos.** Todo recurso con datos lleva `spazia:protected=true` y `prevent_destroy` (R25, R28). Nunca se ejecuta `tofu destroy` sobre `bootstrap` ni `persistent`.

## 4. Pruebas
`tofu fmt -check`, `tofu validate` y `tofu test` por conjunto, con proveedor simulado (sin llamadas a AWS): `bootstrap/tests/state.tftest.hcl` y `iam.tftest.hcl`, `persistent/tests/budgets.tftest.hcl`, `environment/tests/headers.tftest.hcl`. En la CI, el escenario protegido PV-07 de cabeceras de la CDN dio 2 de 2 (MEDIDO, EV-007). Operación local: [`../runbooks/remote-state.md`](../runbooks/remote-state.md).

## 5. Decisiones
- Bloqueo nativo de S3 (`use_lockfile`) en lugar de una tabla de DynamoDB: cumple 06 §10 sin un recurso adicional que pagar ni proteger.
- El rol de la CI conserva el nombre `tesis-spazia-ci` (renombrarlo destruye el rol) y se añade `-ci-plan`; divergencia con el documento de apoyo registrada como delta propuesto (DLT-031). El patrón corregido del depósito en el límite es DLT-030.
- Presupuesto por `import` y no por creación: la cuenta ya lo tenía y el límite solo permite `budgets:View*`; un cambio desde la IaC fallaría por diseño. Los avisos quedan como los fijó el tesista (DLT-032, propuesto).
- La sonda sintética consulta la entrada pública a través de la CDN y no tiene ruta exenta (03 D-13, INV-14); su recurso es de F1.

## Preguntas de defensa
1. **¿Por qué no hay tabla de DynamoDB para el bloqueo?** OpenTofu admite bloqueo nativo en S3 con `use_lockfile`; un objeto `*.tflock` cumple la exclusión mutua sin otro recurso. Ver `infra/tofu/bootstrap/backend.tf`.
2. **¿Qué impide que alguien borre el estado?** Tres capas: `prevent_destroy` en el código, versiones en el depósito y el límite de permisos, que niega borrar el depósito, sus versiones y los `*.tfstate` incluso al rol de despliegue. Ver `infra/tofu/bootstrap/policies/boundary.json.tftpl`.
3. **¿Puede un PR malicioso cambiar la nube?** No: el trabajo de PR asume `-ci-plan`, que solo lee, niega toda escritura en el depósito y niega asumir otros roles; además solo corre para PR del mismo repositorio. Ver `infra/tofu/bootstrap/policies/ci_plan.json.tftpl` y `.github/workflows/infra.yml`.
4. **¿Cómo se detecta un cambio hecho a mano en la consola?** La deriva diaria corre `plan -detailed-exitcode`; si la nube difiere del código sale con 2 y el trabajo falla con un aviso. Ver `.github/workflows/infra.yml`.
5. **¿Por qué el presupuesto se importa en vez de crearse?** Ya existía en la cuenta (AA-01); importarlo lo pone bajo control del código sin cambiar nada, y el plan lo demuestra con «1 to import, 0 to change». Ver `infra/tofu/persistent/budgets.tf`.

## F3 · Respaldo y observabilidad (LOTE-F3-07)
- **Volcado lógico (DLT-008, SD-09, ADR-0017).** `environment/db_backup.tf`: documento de órdenes de SSM (`ssm/db-backup.sh`) y asociación programada (`backup_schedule`, por defecto 08:00 UTC) sobre la instancia del núcleo. `pg_dump -Fc` con la imagen de PostgreSQL 18 (`backup_pg_image`), comprobación con `pg_restore --list`, subida con SSE a `daily/` del depósito `tesis-spazia-<env>-backups` (versionado, cifrado, `spazia:protected`) y copia a `weekly/` los domingos. La contraseña viaja en un `pgpass` temporal, nunca en la línea de órdenes. Un fallo publica `BackupFailure` (alarma `backup-failure`) y deja `status/last-failure.json`.
- **Retención (persistent/storage.tf).** Diarios `daily_dumps_kept_days` (7); semanales `weekly_dumps_kept` × 7 días (28); versiones no vigentes, 7 días; la marca de fallo, 1 día.
- **Copia fuera de la cuenta (DAT-01).** `persistent/backups_offsite.tf`: con `backup_offsite = { bucket_arn, account_id }` crea un rol de réplica con prefijo y límite de permisos, sin comodines, y la réplica a `STANDARD_IA` sin replicar borrados. Sin destino no se crea nada y la copia queda [NO VERIFICADO]. En `environment`, `backup_offsite_enabled` avisa al núcleo.
- **PITR (DLT-041).** `db_backup_retention_days` (1 en el plan gratuito, con `-var`); la restauración a un instante usa `db_restore_source_automated_backups_arn` + `db_restore_time`, y a una instantánea, `db_restore_snapshot_identifier`. El ensayo (CP-30) se registra en `/api/v1/backup-drills`; RTO ≤ 30 min y RPO ≤ 5 min se miden en la nube.
- **Umbrales de DLT-020** como variables de `persistent`: `alarm_dlq_messages_min`, `alarm_queue_oldest_age_seconds`, `probe_silence_intervals`. DLT-043: el `ignore_changes` de `minimum_protocol_version` sigue hasta AA-04 (lo comprueba `environment/tests/backup_mail.tftest.hcl`).
- **Aprovisionador de nodos** (`persistent/node_provisioner.tf`, ADR-0014 §8): Lambda con rol propio y acotado; el núcleo solo tiene `lambda:InvokeFunction` sobre ella.
- Pruebas: `environment/tests/backup_mail.tftest.hcl`, `persistent/tests/{storage,probe}.tftest.hcl`.

Pregunta de defensa: **¿por qué el volcado es una orden de SSM y no un contenedor aparte?** No suma cómputo ni engorda los datos de usuario (tope de 16 KiB); corre en la instancia que ya tiene red hacia la base y rol con permisos mínimos sobre el depósito.
