# SPEC-007 · Nube de `prod`: IaC de `persistent` y `environment`, encendido por ventanas y despliegue por la CI

| Campo | Valor |
|---|---|
| **Fase** | F1 · LOTE-F1-03 (pista D) |
| **Estado** | borrador |
| **FE** | ninguna visible; habilita la web por la CDN y la ingesta en la nube de todas las FE de F1 |
| **RF** | ninguno nuevo |
| **RNF** | RNF-11 (costo acotado), RNF-12 (identidad por nodo), RNF-13 (cabeceras, ya en SPEC-003 R35) |
| **D** | D-01, D-03, D-12, D-13, D-14, D-19, D-20 |
| **INV** | INV-13, INV-14, INV-15, INV-16 (SD-13; sin fila en 03, CFL-017); INV-06 en parte (política IoT) |
| **PV/CP** | PV-05, PV-07 (h) y (j), CP-32; VI-01, VI-04, VI-05, VI-11 |
| **SD** | SD-12, SD-13 |
| **Otros IDs** | AA-04, RS-01, RS-09, RS-12, RG-05, RG-12, OC-03, OC-05, X-14, X-15; 03 §8, §9, §10, §13, §13.2; 06 §10 |
| **Deltas activos** | DLT-003, DLT-008, DLT-013, DLT-020, DLT-022, DLT-030, DLT-031, DLT-032, DLT-033 |
| **Deltas propuestos aquí** | encendido por ventanas frente a SD-13 «continuo desde el día 2» (costo, DAT-09); origen en HTTP:80 restringido a la CDN mientras AA-04 siga abierta (D-13). Ver §6 y ADR-0006 y ADR-0007. La adenda R34 a R40 (ADR-0009) no requiere delta: cumple D-04, D-13 y D-20 sin cambiarlas |
| **Fuentes leídas íntegras** | 03 tabla INV, D-01, D-03, D-12, D-13, D-14, D-19, D-20, §8 (origen), §9, §10, filas VI-01/04/05/11; SD-12, SD-13; 06 §10 y §12 (AA-04); DELTAS DLT-001 a DLT-034; SPEC-003 (R16 a R37, §2.6, §2.11); ADR-0001 a 0005; `infra/tofu/{bootstrap,persistent,environment}`; `.github/workflows/infra.yml`; `.dev/lotes/F1-PLAN.md` |

Esta especificación refina para F1 lo que SPEC-003 fijó en F0 (R16 a R21, R25 a R37 y la tabla de parámetros §2.11); no lo repite. Cada «Decisión:» cita el paso del método de diseño de detalle (paso 1: el maestro; paso 2: documentación oficial; paso 3: ADR o DLT; paso 4: nunca contra una D-##).

## 1. Requisitos

### Historias

- Como **tesista**, quiero encender `prod` solo durante las ventanas de prueba y apagarlo sin perder datos ni la identidad de los nodos, para no pasar de 25 USD al mes.
- Como **operador**, quiero entrar a la web y a la API por una sola dirección HTTPS, aunque el núcleo se reemplace.
- Como **administrador**, quiero que una caída del núcleo no pierda mensajes de los nodos y que el servicio se recupere solo.

### Requisitos (EARS)

**Conjunto `persistent` (vive siempre; costo casi nulo)**

| R# | Requisito | IDs | Verificación |
|---|---|---|---|
| R1 | El sistema debe crear el tipo de cosa `tesis-spazia-prod-node` y una política IoT cuyos recursos se acoten con la variable del nombre de la cosa conectada (cliente = cosa; publicar y suscribir solo en los tópicos del contrato AsyncAPI de SPEC-006 bajo el nombre de la propia cosa); ningún recurso `*`. | RNF-12, INV-06, SD-12, D-12 | `tofu test` (proveedor simulado): el documento de la política usa la variable del nombre de la cosa y no tiene `*`; prueba en vivo en LOTE-F1-04 |
| R2 | El sistema debe crear la regla `tesis_spazia_prod_ingest` (Basic Ingest, SQL 2016) que envía a la cola de ingesta solo si `clientid() = topic(n)` y cuya acción de error envía a la DLQ. | INV-06, VI-04, D-05, 03 §10 | `tofu test`: condición en el SQL y `error_action` hacia la DLQ |
| R3 | El sistema debe crear la regla de presencia (eventos de conexión y desconexión del ciclo de vida) hacia la cola de ingesta, con la misma acción de error. | D-12, SPEC-006 | `tofu test` |
| R4 | El sistema debe crear la cola de ingesta y su DLQ con retención de 14 días, `maxReceiveCount` 5 y cifrado en reposo, marcadas `spazia:protected=true` y con `prevent_destroy`. | VI-04, D-14, DLT-020 | `tofu test` y `tofu plan` |
| R5 | El sistema debe crear los depósitos de la web, de artefactos, de respaldos (versionado, cifrado, `spazia:protected=true`, ciclo de vida con `weekly_dumps_kept`; DLT-008) y de fotos (`spazia:protected=true`), todos con bloqueo de acceso público y política que exige TLS. | DLT-008, SD-12, RS-12 | `tofu test` |
| R6 | El sistema debe crear el repositorio de imágenes `tesis-spazia-prod-core` con etiquetas inmutables, análisis al subir y ciclo de vida que conserva `image_versions_kept` (10) imágenes. | 06 §10, OC-05 | `tofu test` |
| R7 | El sistema debe crear el secreto de la cabecera del origen como dos valores (vigente y siguiente) generados en la IaC y guardados cifrados en `/tesis-spazia/prod/edge/origin-verify`; los demás secretos de §2.11 de SPEC-003 los carga el tesista y la IaC solo declara sus nombres. | D-13, SD-12, SPEC-003 §2.11 | `tofu test`; con `spazia-read`, `describe-parameters` lista los nombres (nunca los valores) |
| R8 | Mientras `probe_enabled` sea verdadero, el sistema debe invocar cada `probe_interval_minutes` una sonda fuera de la VPC que consulta la salud pública por la CDN y publica su latido y su resultado como métricas. | D-19, INV-16, 03 §8 | `tofu test`; en vivo, métrica de latido presente (EV) |
| R9 | Cuando la sonda observe 3 fallas consecutivas con el entorno encendido, el sistema debe marcar la instancia del grupo como no sana para que el grupo la reemplace. | INV-16, SD-13, DLT-013 | PV-05 y CP-32 (ensayo, tiempo MEDIDO) |
| R10 | Cuando el entorno esté apagado, la sonda debe emitir solo su latido, sin fallas ni acciones sobre el grupo. | D-14, R8 | `tofu test` de la configuración y prueba unitaria de la sonda |
| R11 | El sistema debe crear las alarmas de DLT-020 que dependen de recursos persistentes: edad del mensaje más antiguo de la cola (`alarm_queue_oldest_age_seconds`, 300 s), DLQ con al menos 1 mensaje, bytes entrantes de IoT y silencio de la sonda (datos ausentes cuentan como falla), con aviso al correo del tesista. | DLT-020, D-19, INV-15, RS-09 | `tofu test` y lectura con `spazia-read` |
| R12 | El sistema debe conservar el presupuesto importado de 25 USD con avisos al 85 % real, 100 % real y 100 % previsto. | INV-15, RNF-11, DLT-032 | `tofu plan -detailed-exitcode` con salida 0 |

**Conjunto `environment` (se crea y se retira por ventana)**

| R# | Requisito | IDs | Verificación |
|---|---|---|---|
| R13 | El sistema debe crear la VPC `10.40.0.0/16` con 2 subredes públicas y 2 privadas /20 en 2 zonas, un extremo de enlace de S3 y ninguna NAT, ninguna API de entrada ni extremos de interfaz; las tablas de las subredes privadas no tienen ruta a Internet. | D-13, VI-05, INV-14 | `tofu test`: sin `aws_nat_gateway` ni ruta `0.0.0.0/0` privada |
| R14 | El sistema debe permitir al grupo del núcleo solo entrada 443 (y 80 mientras rija R30) desde la lista de prefijos gestionada de origen de la CDN, salida 443 a Internet y 5432 al grupo de la base; el grupo de la base solo admite 5432 desde el grupo del núcleo y no tiene salida. | D-13, INV-14, PV-07 (h) | `tofu test`; en vivo, conexión directa al origen sin respuesta (EV) |
| R15 | El sistema debe crear la plantilla y el grupo del núcleo: t4g.small ARM, créditos `standard`, IMDSv2 con límite de saltos 1, sin par de llaves, disco cifrado que se borra con la instancia, grupo de tamaño 1 (mín = máx), sin balanceador, en subredes públicas. | D-03, D-14, INV-13 | `tofu test` |
| R16 | El sistema debe dar a la instancia un rol que solo lee `/tesis-spazia/prod/*`, baja imágenes del repositorio de R6, consume la cola de ingesta, escribe en los depósitos que le tocan, publica registros y métricas, asocia su propia IP elástica y, con AA-04, cambia solo el registro del origen y `_acme-challenge`. | SD-12, D-13, INV-13 | `tofu test`: recursos acotados por ARN; ningún `*` salvo donde la API no admite recurso (lista cerrada) |
| R17 | Cuando la instancia arranque, el sistema debe asociar la IP elástica del entorno, leer el resumen `core/image/current`, bajar la imagen por resumen y ejecutarla con `HEALTHCHECK`, límites de memoria medidos (X-14) y reinicio por `systemd`. | D-14, D-03, X-14, SD-13 | En vivo: salud verde por la CDN tras el arranque (EV) |
| R18 | Si el contenedor del núcleo queda no sano, el sistema debe reiniciarlo en ≤ 5 min; si la falla persiste, R9 reemplaza la instancia y el servicio vuelve en ≤ 10 min desde la falla. | INV-16, SD-13, DLT-013 | PV-05 y CP-32, tiempos MEDIDOS |
| R19 | Mientras `power_on` sea verdadero, el sistema debe crear la base PostgreSQL 18 `db.t4g.micro`, 20 GB cifrados, una zona, sin acceso público, en las subredes privadas, con retención de respaldos de 7 días, instantánea final y conservación de respaldos automáticos al retirarla. | D-01, D-03, VI-01, INV-13 | `tofu test`; `check "power_on_profiles"` |
| R20 | Mientras `power_on` sea verdadero, el sistema debe crear la distribución de la CDN (`pay_as_you_go`) con la web en el depósito de R5 por control de acceso de origen y con la política de cabeceras solo en el comportamiento por defecto; `/api/*`, `/auth/*` y `/api/v1/stream` van al origen del núcleo sin caché, con todas las cabeceras, cookies y consultas del visitante y la cabecera secreta de R7 (valor vigente). | D-13, DLT-003, X-15, SPEC-003 R35 | `tofu test`; PV-07 (cabeceras, ya protegido) |
| R21 | El sistema debe exigir HTTPS al visitante con TLS 1.2 como mínimo y redirigir HTTP a HTTPS. | D-13, RS-01 | `tofu test` |
| R22 | Donde `waf_enabled` sea verdadero, el sistema debe asociar a la CDN las 5 reglas de `local.waf_rules`; su activación cuesta 10,13 USD/mes [CALCULADO, 06 §10] y requiere el «sí» del tesista. | D-13, RS-09 | `tofu test` con ambos valores |
| R23 | El sistema debe crear la alarma de saldo de créditos de CPU con el umbral `alarm_cpu_credit_balance_min` dado en el `apply` (sin valor por defecto). | DLT-020, D-03 | `tofu validate` exige el valor |
| R24 | El sistema debe publicar el estado del entorno en `/tesis-spazia/prod/environment/state` (encendido o apagado y dominio de la CDN) para la sonda, la CI y la deriva. | D-19, R10, R31 | `tofu test` |

**Encendido por ventanas y costo**

| R# | Requisito | IDs | Verificación |
|---|---|---|---|
| R25 | Cuando el tesista cierre una ventana, el sistema debe retirar con `power_on=false` y `apply` (nunca `tofu destroy`) la base (con instantánea final), el grupo y su plantilla, la IP elástica, la CDN, el filtrado y las alarmas del entorno; la red, sin costo, se conserva. | D-14, SD-13, INV-13, RNF-11 | `tofu plan` con `power_on=false`: solo retiros esperados; ningún recurso `spazia:protected` se retira |
| R26 | Cuando el tesista abra una ventana, el sistema debe recrear la base desde la última instantánea final (`db_restore_snapshot_identifier`) y conservar datos, nodos y certificados. | VI-11, INV-13, CP-32 | CP-32: conteos de filas iguales antes y después; un nodo vuelve a publicar sin reprovisionarse (EV) |
| R27 | Mientras el entorno siga encendido más de `max_window_hours` (12 por defecto), el sistema debe avisar al correo del tesista. | INV-15, RNF-11 | `tofu test` de la alarma |
| R28 | El sistema debe mantener el gasto del mes bajo el primer aviso del presupuesto (21,25 USD [CALCULADO]) con el tope de horas de ventana de §2.4. | RNF-11, INV-15, DAT-09 | Lectura de costo con `spazia-read` al cierre de cada ventana (EV) |

**CI y AA-04**

| R# | Requisito | IDs | Verificación |
|---|---|---|---|
| R29 | Cuando un cambio del núcleo llegue a `main`, la CI debe construir la imagen ARM multietapa con SBOM y ≤ 200 MB, subirla por resumen con `tesis-spazia-ci`, mover `core/image/current` a `previous`, escribir el nuevo resumen y, si el entorno está encendido, renovar la instancia; si está apagado, solo publicar. | 06 §10, OC-05, DLT-031, SPEC-003 R32 | Ejecución en `main` (EV); tamaño MEDIDO |
| R30 | Mientras AA-04 siga abierta, el origen del núcleo debe servir HTTP:80 solo a la lista de prefijos de la CDN y rechazar con 403 toda petición sin la cabecera secreta; la web y la API llegan al visitante por HTTPS con el certificado propio de la CDN. | AA-04, D-13, INV-14 | En la instancia (Session Manager): sin cabecera → 403; por la CDN → 200 (EV) |
| R31 | Cuando un cambio de la web llegue a `main`, la CI debe subirla al depósito de R5 con `Cache-Control` por tipo (HTML sin caché; recursos con huella inmutables un año; X-15) e invalidar solo las rutas sin huella si la CDN existe. | 06 §10, X-15 | Ejecución en `main` (EV) |
| R32 | La CI debe planear `bootstrap`, `persistent` y `environment` en PR con `tesis-spazia-ci-plan` (`-lock=false`) y detectar deriva a diario con `-detailed-exitcode`, leyendo `power_on` de R24; ningún trabajo de la CI aplica la IaC. | SPEC-003 R30, R37, DLT-031 | Trabajo de deriva con salida 0 (EV) |
| R33 | Cuando AA-04 se cierre, el sistema debe crear la zona y el registro del origen (TTL 60 s) hacia la IP elástica, emitir el certificado del origen por ACME DNS-01 al arrancar, guardarlo cifrado en Parameter Store, pasar el origen a HTTPS:443 y retirar la regla del puerto 80. | AA-04, D-13 | `tofu plan`; prueba TLS del origen desde la sonda (EV) |

**Conexión y *bootstrap* de la base (adenda 2026-11-26, ADR-0009; extiende R7, R16, R17 y R19)**

| R# | Requisito | IDs | Verificación |
|---|---|---|---|
| R34 | Cuando la instancia arranque con la base en RDS, el sistema debe entregar al núcleo `SPAZIA_DB_URL` = `jdbc:postgresql://<anfitrión>:<puerto>/spazia?sslmode=verify-full&sslrootcert=/etc/spazia/rds-ca.pem` (anfitrión y puerto de la base del entorno, pasados por la IaC), `SPAZIA_DB_APP_USER=spazia_app`, `SPAZIA_DB_OWNER_USER=spazia_owner` y sus contraseñas leídas de R36, por el archivo de entorno en memoria (como la cabecera de R7), y montar en solo lectura el paquete de CA regional de RDS descargado por HTTPS al arrancar. | D-20, D-13, ADR-0002 | `tofu test`: la plantilla recibe anfitrión y puerto de `aws_db_instance`; en ventana, `pg_stat_ssl.ssl = true` para las sesiones de `spazia_app` (EV) |
| R35 | Mientras `power_on` sea verdadero, la base debe usar un grupo de parámetros propio de la familia `postgres18` con `rds.force_ssl=1`, `shared_preload_libraries` que incluya `pg_cron` y `cron.database_name=spazia`, para que `pg_cron` exista antes de la primera migración. | D-04, D-13, INV-14 | `tofu test` de los tres parámetros; en ventana, `pg_extension` lista `pg_cron`, `pg_partman` y `btree_gist`, y `cron.job` tiene los trabajos de las migraciones (EV) |
| R36 | El sistema debe generar en `persistent` las contraseñas de `spazia_owner` y `spazia_app` (40 caracteres alfanuméricos) como valores efímeros y guardarlas como `SecureString` en `/tesis-spazia/prod/db/owner-password` y `/tesis-spazia/prod/db/app-password` con valor de solo escritura (`value_wo`, `value_wo_version` de la variable `db_role_password_version`), marcadas `spazia:protected=true` y con `prevent_destroy`; ningún valor entra al estado ni lo carga una persona. | SD-12, D-20, Constitución 12 | `tofu test`: tipo `SecureString`, sin `value` en el recurso; `tofu show -json` del estado sin el valor (búsqueda de la clave `value` vacía o nula) |
| R37 | Cuando la instancia arranque, el sistema debe ejecutar una unidad única `spazia-db-init` antes del núcleo que descargue el paquete de CA, espere la base (hasta 10 min) y, si el modo de R38 está activo, aplique `bootstrap.sql` con el usuario administrador y fije las contraseñas de R36 como verificadores SCRAM-SHA-256; al terminar bien deja la marca `/run/spazia/db-ready`, sin la cual el núcleo no arranca; ejecutarla dos veces no cambia nada ni falla. | INV-13, INV-16, ADR-0002 | En ventana: dos arranques seguidos (reinicio de la unidad) terminan con éxito y los conteos de filas no cambian (EV) |
| R38 | El sistema debe ofrecer `db_bootstrap` (`auto` por defecto, `always`, `never`); con `auto`, el modo está activo solo si la base del `apply` es nueva (sin `db_restore_snapshot_identifier` ni `db_restore_time`). | INV-13, SD-12 | `tofu test` con base nueva, restaurada y cada valor |
| R39 | Solo mientras el modo de R38 esté activo, el rol de la instancia debe poder ejecutar `secretsmanager:GetSecretValue` sobre el ARN exacto del secreto administrado de la base; el límite de permisos admite `secretsmanager:GetSecretValue` y `secretsmanager:DescribeSecret` solo sobre `arn:aws:secretsmanager:us-east-1:<cuenta>:secret:rds!db-*`. | SD-12, INV-13, Constitución 13 | `tofu test` (sentencia presente o ausente según el modo; sin `*`); en ventana, `iam simulate-principal-policy` del rol: permitido con el modo activo y denegado tras `db_bootstrap=never` (EV) |
| R40 | El sistema no debe poner la contraseña del administrador en el entorno del núcleo, ni ninguna contraseña en la línea de órdenes, en los datos de usuario, en el registro de arranque ni en los registros del contenedor; las credenciales del *bootstrap* viven en `/run/spazia/db-init/` con permisos 0600 y se borran al terminar. | Constitución 12, SD-12, ADR-0002 | `tofu test`: la plantilla no contiene `set -x` ni contraseñas; en ventana, el registro de la unidad solo tiene sus mensajes fijos y `core.env` no tiene `spazia_admin` (comprobación de presencia de claves, nunca de valores) (EV) |

### Criterios de aceptación

- **Dado** `prod` encendido con datos sintéticos, **cuando** se termina la instancia del grupo, **entonces** la sonda detecta la falla, el grupo crea otra y la salud por la CDN vuelve en ≤ 10 min sin pérdida de filas (R9, R18; INV-13, INV-16; PV-05, CP-32).
- **Dado** una ventana cerrada con `power_on=false`, **cuando** se abre otra desde la instantánea final, **entonces** los conteos por tabla coinciden y un nodo emulado publica sin reprovisionarse (R25, R26; VI-11, CP-32).
- **Dado** el entorno encendido, **cuando** alguien llama a la IP del origen desde Internet, **entonces** no hay respuesta; **y cuando** se llama desde la instancia sin la cabecera, **entonces** responde 403 (R14, R30; INV-14, PV-07 (h)).
- **Dado** la base creada, **cuando** se consulta su configuración, **entonces** no es pública y su grupo no tiene entrada desde Internet (R14, R19; INV-14, PV-07 (j)).
- **Dado** el núcleo caído, **cuando** los nodos publican, **entonces** los mensajes esperan en la cola hasta 14 días y los que fallan en la regla van a la DLQ (R2, R4; VI-04).
- **Dado** `persistent` y `environment` aplicados, **cuando** corre la deriva, **entonces** `plan -detailed-exitcode` sale con 0 y el presupuesto tiene sus 3 avisos (R12, R32; INV-15).

### Fuera de alcance

Aprovisionamiento de nodos y certificados X.509 (LOTE-F1-04); consumo de la cola y filtro de la cabecera en el núcleo (lotes 02 y 05; aquí solo se exige su efecto); volcado diario a respaldos (lote 08); P3 (`db_multi_az`); entornos distintos de `prod`; aplicar la IaC desde la CI.

## 2. Diseño

### 2.1 Recursos por conjunto

| Conjunto | Recursos nuevos | Notas |
|---|---|---|
| `persistent` | tipo de cosa y política IoT, reglas de ingesta y presencia, rol de las reglas, colas, depósitos (web nuevo: `${name_prefix}-web`), repositorio de imágenes, parámetros no secretos, secreto de la cabecera, sonda (función, programación, rol, registro), tema de avisos, alarmas de R11 y R27, presupuesto | Datos con `spazia:protected=true` y `prevent_destroy` |
| `environment` | VPC, subredes, puerta de Internet, tablas, extremo de S3, grupos de seguridad (siempre); IP elástica, rol y perfil de la instancia, plantilla, grupo, base y su grupo de subredes, CDN, control de acceso de origen, filtrado, alarmas de R23, parámetro de R24 (según `power_on`) | La base no lleva `spazia:protected` (se retira por diseño); sus instantáneas finales sí |

Decisión: la red se conserva con `power_on=false` · Motivo: no tiene costo y acorta el encendido (paso 1: 03 §9 no cobra VPC, subredes ni extremo de enlace; D-14 enciende por fases).

Decisión: el origen se alcanza por una IP elástica del entorno que la instancia se asocia al arrancar · Motivo: D-13 la admite como alternativa de igual costo (3,65 USD/mes de IPv4 [CALCULADO, 03 §9]) y sirve sin dominio; con AA-04 el registro del origen apunta a ella y la instancia ya no reescribe DNS (paso 1 y paso 3: ADR-0007, toca seguridad).

Decisión: el secreto de la cabecera del origen se genera en la IaC (dos valores) y no lo maneja ninguna persona · Motivo: es el patrón de la documentación oficial de la CDN para orígenes personalizados; queda en el estado, que ya está cifrado y restringido (SPEC-003 R36) (paso 2).

Decisión: los secretos de §2.11 (conexión a la base, proveedor del asistente, correo del administrador semilla) no son recursos de la IaC · Motivo: así su valor nunca entra al estado; el tesista los carga y la verificación solo lista nombres (paso 1: SD-12, Constitución 12). **Revisada el 2026-11-26 por ADR-0009 para la base:** el anfitrión lo pasa la IaC (no es secreto) y las contraseñas de los roles las genera la IaC con valor de solo escritura (R36), que tampoco entra al estado; `/db/connection` deja de existir. El proveedor del asistente y el correo semilla siguen como estaban.

### 2.2 Flujo de una ventana

1. Abrir: `dev-infra` aplica `environment` con `power_on=true`, `db_restore_snapshot_identifier` = última instantánea final, `alarm_cpu_credit_balance_min` dado.
2. La instancia arranca (R17); la sonda lee R24 y pasa a verde (R8).
3. Humo: salud por la CDN 200, conteos por tabla, un nodo emulado publica.
4. Cerrar: `power_on=false` y `apply`; la base deja su instantánea final; la sonda vuelve a solo latido (R10).
5. Se anota en la bitácora la hora de apertura y cierre y el costo leído.

### 2.3 Seguridad

Sin SSH (Session Manager); IMDSv2; roles con límite de permisos de bootstrap y prefijo `tesis-spazia-*`; la política de despliegue de bootstrap ya cubre todos los servicios de este lote [SUPUESTO: si el límite rechaza el rol de la instancia o de la sonda, el arreglo es un cambio de IAM en bootstrap y requiere el «sí»]. El estado guarda la cabecera secreta: depósito cifrado y versionado, lectura solo por los roles de Spazia.

### 2.4 Costo

| Concepto | USD | Etiqueta |
|---|---|---|
| `prod` continuo con CDN `pay_as_you_go` | 45,38/mes | CALCULADO (06 §10) |
| Conjunto efímero P2 (EC2 12,26 + EBS 1,60 + IPv4 3,65 + RDS 11,68 + 2,30) | 31,49/mes ≈ 0,043/h | CALCULADO (03 §9) |
| Fijo de `persistent` (ECR 0,10 + S3 0,07 + observabilidad 1,00 + IoT 0,06 + dominio y zona 1,75 con AA-04) | ≈ 2,98/mes | CALCULADO (03 §9) |
| Instantáneas y respaldos retenidos con el entorno apagado | ≈ 0,2/mes | ESTIMADO [NO VERIFICADO] |
| Tope de horas de ventana hasta el aviso del 85 % (21,25 − 3,18) / 0,043 | ≈ 420 h/mes | CALCULADO |
| Integración de referencia (176 h de nube) | 12,28 | CALCULADO (03 §9) |

El tráfico de la CDN y el filtrado (si se activa) se suman aparte. Las cifras por hora no están medidas: la primera ventana registra el costo real (EV) [NO VERIFICADO].

### 2.5 Observabilidad

Métricas de la sonda (latido, éxito, latencia), alarmas de R11, R23 y R27 al tema de avisos; registros del contenedor con retención corta (03 §9: observabilidad 1,00 USD/mes).

### 2.6 Contratos

Sin cambios en `contracts/`. La ruta de salud `/api/v1/health` es la de SPEC-003 R32 [SUPUESTO ya declarado allí].

## 3. Tareas

Ver `.dev/lotes/LOTE-F1-03/contrato.md` (tareas, orden de `apply`, paradas y reversión).

## 4. Verificación

| Comando o prueba | Resultado esperado | R# |
|---|---|---|
| `tofu fmt -check -recursive infra` | sin diferencias | todos |
| `tofu init -backend=false` y `tofu validate` en cada conjunto | válido | todos |
| `tofu test` en `persistent` y `environment` | verde | R1 a R7, R10 a R16, R19 a R25, R27 |
| `tofu plan -detailed-exitcode` tras cada `apply` | 0 | R12, R32 |
| `tofu plan` con `power_on=false` | solo retiros esperados | R25 |
| PV-05 y CP-32 (ensayo en `prod` con datos sintéticos) | ≤ 5 min reinicio, ≤ 10 min reemplazo, sin pérdida | R9, R18, R26 |
| Conexión directa a la IP del origen y prueba desde la instancia | sin respuesta; 403 sin cabecera | R14, R30 |
| Lectura con `spazia-read` de presupuesto, alarmas, base y parámetros (solo nombres) | presentes; base no pública | R11, R12, R19, R7 |
| Ejecución de la CI en `main` | imagen ≤ 200 MB, web publicada | R29, R31 |
| `tofu test` de `environment` y `persistent` con los casos de R34 a R40 | verde | R34 a R40 |
| En ventana: estado de `spazia-db-init` y `spazia-core`, salud por la CDN, extensiones, `cron.job`, `pg_stat_ssl`, simulación de IAM antes y después de `db_bootstrap=never` | unidad terminada, 200, tres extensiones, trabajos agendados, TLS en todas las sesiones del núcleo, permitido → denegado | R34, R35, R37, R39 (INV-13, INV-14) |

Evidencia prevista: una fila EV por ventana (costo leído), una por PV-05 y CP-32 (tiempos MEDIDOS) y una por INV-14; FIG prevista: diagrama de la nube de `prod` encendida y apagada.

## 5. Antecedente en el prototipo

El MVP desplegaba con llaves de larga vida y sin IaC. Se toma la lección (credenciales cortas por OIDC, IaC desde el inicio, encendido y apagado reproducible); no se copia nada.

## 6. Riesgos

- **SD-13 frente al presupuesto.** SD-13 pide `prod` continuo desde el día 2; cuesta 45,38 USD/mes frente a 25. Esta SPEC aplica ventanas (ADR-0006) y propone un delta (costo, DAT-09) que decide el tesista; mientras no lo acepte, rige lo que él decida.
- **Origen sin TLS hasta AA-04.** Entre la CDN y el origen la cabecera viaja sin cifrar; lo mitigan la lista de prefijos y la rotación de dos valores. Delta propuesto sobre D-13 y ADR-0007.
- **CDN lenta de crear y retirar** (varios minutos por ventana) [NO VERIFICADO]; si molesta, se evalúa dejarla deshabilitada en vez de retirarla.
- **Tiempo de espera del flujo SSE** por la CDN: el núcleo debe enviar latidos antes del límite de respuesta del origen [SUPUESTO, SPEC-006].
- **Olvidar cerrar una ventana:** lo cubren R27 y los avisos del presupuesto.
- **Administrador al alcance del rol (R39).** Mientras el modo de R38 esté activo, el contenedor (red del anfitrión) podría leer el secreto del administrador con el rol de la instancia; se acota a ventanas con base nueva o forzadas y se retira con `db_bootstrap=never` tras comprobar el *bootstrap* (ADR-0009 §5).
- **Base ya creada sin el grupo de parámetros.** Los parámetros estáticos de R35 exigen reiniciar la base; la primera migración no debe correr antes [SUPUESTO: la base de la ventana de F1 aún no tiene esquema, porque Flyway nunca conectó].
- **Nombres por confirmar en la instancia** [NO VERIFICADO]: paquete del cliente `psql` en Amazon Linux 2023 (`postgresql17` u otro ≥ 16), URL del paquete de CA regional y etiqueta de RDS en su secreto administrado.
- Pregunta abierta: ¿el tesista acepta el encendido por ventanas como modo de `prod` hasta DAT-09? (recomendación: sí, con el tope de §2.4).
