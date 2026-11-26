---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto del proyecto; revisa el tesista al cerrar F1
consulted: responsable de infraestructura (medición de la ventana de F1)
informed: orquestador, responsables del núcleo y de calidad
---

# ADR-0009 · Conexión del núcleo a la base de `prod` y *bootstrap* de roles con el usuario administrador

Registra cómo llega la conexión a la base al núcleo en la nube, quién ejecuta `bootstrap.sql` en RDS y dónde viven las contraseñas de `spazia_owner` y `spazia_app`. Toca D-03 y D-20 («secretos inyectados al arrancar»), D-04 (pg_partman y pg_cron mantienen las particiones), D-13 («la base usa TLS»), SD-12 (mínimo privilegio), INV-13 e INV-14, y ADR-0002 (Flyway como `spazia_owner`, la aplicación como `spazia_app`). Extiende SPEC-007 R16, R17 y R19 con R34 a R40. No cambia el QUÉ del producto ni un criterio de prueba: no requiere delta.

## 1. Contexto

- En la primera ventana de F1 el núcleo no arranca: `Connection to localhost:5432 refused` en `flywayInitializer` [MEDIDO]. El arranque de la instancia no inyecta `SPAZIA_DB_URL` ni las credenciales, y el núcleo cae al valor local por defecto.
- La base usa `manage_master_user_password=true` (usuario `spazia_admin`; secreto administrado y rotado por RDS en Secrets Manager, fuera de `/tesis-spazia/prod/*`). El rol de la instancia no puede leerlo y el límite de permisos no admite `secretsmanager:*`.
- `bootstrap.sql` (extensiones, roles con `LOGIN`, permisos) exige `rds_superuser` y nadie lo ejecuta en la nube. Sin él, Flyway no tiene `spazia_owner`.
- La base usa el grupo de parámetros por omisión: `pg_cron` no está precargado ni `cron.database_name` apunta a `spazia`; `bootstrap.sql` omite `pg_cron` en silencio y las migraciones solo agendan el mantenimiento si el esquema `cron` existe al migrar. La primera migración en `prod` sin `pg_cron` deja el mantenimiento de particiones sin agendar para siempre (D-04).
- SPEC-007 §2.1 decidió que el tesista cargaría `/db/connection`; no hay procedimiento ni necesidad: el anfitrión de la base lo conoce la IaC.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | No cambiar: el tesista carga `/db/connection` a mano y ejecuta el *bootstrap* por un túnel | Sin cambios de IaC | Paso manual en cada base nueva; el secreto del administrador pasa por una persona y por el chat (Constitución 12); no se repite solo al reemplazar la instancia |
| B | El núcleo ejecuta el *bootstrap* al arrancar con el usuario administrador | Un solo proceso | La aplicación queda con credenciales de `rds_superuser` en su entorno; contradice ADR-0002 y SD-12 |
| C | Función en la VPC o proveedor `postgresql` de la IaC ejecutan el *bootstrap* | Fuera de la instancia | La base es privada y sin NAT: la función necesita extremos de interfaz (prohibidos por R13) y la IaC no alcanza la base desde fuera |
| D | Contraseña maestra propia (solo escritura) en Parameter Store bajo el prefijo | Sin Secrets Manager ni cambio del límite | Se pierde la rotación administrada por RDS; el rol ya lee todo el prefijo, así que el administrador sería legible siempre salvo una denegación explícita; cambia una decisión vigente de SPEC-007 |
| **E** | Unidad de arranque `spazia-db-init` en la instancia, antes del núcleo: descarga el paquete de CA de RDS y, solo en modo *bootstrap*, lee el secreto administrado de RDS, aplica `bootstrap.sql` y fija las contraseñas de los dos roles; contraseñas generadas por la IaC con valor de solo escritura en Parameter Store | Automático e idempotente; el administrador nunca entra al entorno del núcleo; el permiso sobre su secreto existe solo en ventanas con base nueva o forzadas; ningún valor entra al estado ni lo ve una persona | El contenedor comparte el rol de la instancia: durante el modo *bootstrap* podría leer el secreto del administrador (riesgo residual acotado en el tiempo) |

## 3. Decisión

Se adopta **E**. Gana por mínimo privilegio en el tiempo (el permiso del administrador solo vive mientras hace falta), por cero pasos manuales con secretos y por repetirse sola al reemplazar la instancia (INV-16).

- **Conexión.** La IaC pasa al arranque el anfitrión y el puerto de `aws_db_instance.this[0]`; el núcleo recibe `SPAZIA_DB_URL=jdbc:postgresql://<anfitrión>:<puerto>/spazia?sslmode=verify-full&sslrootcert=/etc/spazia/rds-ca.pem`, con el paquete de CA regional de RDS montado en solo lectura. Un grupo de parámetros propio (`postgres18`) fija `rds.force_ssl=1`, `shared_preload_libraries=pg_cron` y `cron.database_name=spazia`.
- **Contraseñas.** `persistent` genera dos contraseñas efímeras (40 caracteres alfanuméricos) y las escribe como `SecureString` en `/tesis-spazia/prod/db/owner-password` y `/tesis-spazia/prod/db/app-password` con `value_wo` y `value_wo_version`; el valor no entra al estado. Rotar = subir la versión y abrir una ventana en modo `always`.
- **Bootstrap.** Variable `db_bootstrap` (`auto` por defecto, `always`, `never`); `auto` lo activa solo si la base es nueva (sin instantánea ni punto en el tiempo). En modo activo, la unidad espera la base, lee el secreto administrado, aplica `bootstrap.sql` (incrustado en el arranque desde `backend/src/main/resources/db/bootstrap/`) y fija las contraseñas como verificadores SCRAM-SHA-256 calculados en la instancia, de modo que ningún registro de la base contenga la contraseña. Credenciales solo en archivos de `/run` con permisos 0600, nunca en la línea de órdenes; se borran al terminar.
- **IAM.** El rol de la instancia gana `secretsmanager:GetSecretValue` sobre el ARN exacto del secreto administrado de la base, solo con el modo activo. El límite de permisos admite `secretsmanager:GetSecretValue` y `secretsmanager:DescribeSecret` solo sobre `secret:rds!db-*` de la cuenta en us-east-1. Las contraseñas de los roles ya las cubre la lectura de `/tesis-spazia/prod/*` (R16).

## 4. Consecuencias

- **Buenas.** El núcleo arranca sin pasos manuales; `pg_cron` existe antes de la primera migración (D-04); la conexión verifica el certificado de la base (D-13); ADR-0002 se cumple también en la nube.
- **Malas.** Un recurso nuevo (grupo de parámetros) y un cambio del límite de permisos en `bootstrap`; la base ya creada en la ventana de F1 debe reiniciarse para tomar los parámetros estáticos; el arranque crece unos 4 KB (tope de 16 KB de los datos de usuario).
- **Obligaciones.** SPEC-007 R34 a R40; `docs/architecture/data-model.md` (fila *Bootstrap*); `infra/tofu/environment/README.md` (modo `db_bootstrap` y rotación); `persistent` deja de listar `/db/connection` como parámetro que carga el tesista.

## 5. Mejor argumento en contra

«El contenedor usa la red del anfitrión y obtiene las credenciales del rol: mientras dure el modo *bootstrap*, un núcleo comprometido puede leer el secreto del administrador; lo correcto es un rol separado». Respuesta: un segundo rol exige otro cómputo o bloquear IMDS al contenedor, que lo necesita para la cola, IoT y S3 (D-13, hop 1). El riesgo se acota a ventanas con base nueva o forzadas, RDS rota el secreto, el núcleo no depende del SDK de Secrets Manager y, tras comprobar el *bootstrap*, se reaplica con `db_bootstrap=never` para retirar el permiso. La respuesta es suficiente para un solo entorno; con balanceador y varias réplicas (D-14) se reabre.

## 6. Condición de cambio

Segunda réplica, paso a ECS o Fargate (rol de tarea separado), aparición de extremos de interfaz en la VPC, o una auditoría que exija aislar el administrador de todo cómputo de la aplicación. Reabre el arquitecto.

## 7. Verificación

`tofu test` de `environment` y `persistent` (R34 a R40); en ventana: unidad de arranque sin fallas, salud por la CDN 200, `pg_cron` y `pg_partman` presentes, `ssl` verdadero en `pg_stat_ssl` para las conexiones del núcleo, simulación de IAM que niega el secreto del administrador con `db_bootstrap=never`. Fila EV prevista por la ventana (MEDIDO).
