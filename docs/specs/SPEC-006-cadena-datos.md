# SPEC-006 · Cadena de datos del nodo al navegador: contratos, esquema, ingesta, tiempo real, órdenes, agente y emulador

| Campo | Valor |
|---|---|
| **Fase** | F1 |
| **Estado** | borrador |
| **FE** | FE-39, FE-42, FE-45 (consumen), FE-51, FE-55, FE-56, FE-63, FE-82, FE-101, FE-104 (ubicación y polígono) |
| **RF** | RF-01, RF-02, RF-03, RF-04, RF-05, RF-06, RF-07, RF-08, RF-14, RF-29 |
| **RNF** | RNF-01, RNF-03, RNF-04, RNF-05, RNF-06, RNF-07, RNF-08, RNF-12, RNF-14, RNF-15, RNF-16 |
| **D** | D-02, D-03, D-05, D-06, D-07, D-08, D-11, D-12, D-13, D-14, D-19, D-20, D-28 |
| **INV** | INV-01, INV-02, INV-03, INV-06, INV-07, INV-08, INV-13, INV-14, INV-15, INV-18 |
| **PV/CP** | PV-01, PV-04, PV-05, PV-07 (b); CP-01, CP-02, CP-04, CP-15, CP-16, CP-18, CP-19 |
| **SD** | SD-03 (ampliación), SD-04, SD-05, SD-06, SD-07 |
| **Deltas activos** | DLT-008, DLT-013, DLT-016, DLT-023, DLT-024, DLT-025, DLT-026, DLT-027, DLT-028, DLT-034, DLT-035, DLT-036, DLT-037; CAMBIO-004 |
| **Fuentes leídas íntegras** | 02 §1, §1.2, §2, §2.3, §4, §8, §8.1 a §8.4; 03 §1, §3, §4, §5, §6, §7 (F-01, F-06), §8, §9; 03 D-02, D-03, D-04, D-05, D-06, D-07, D-08, D-11, D-12, D-13, D-14, D-19, D-20, D-28; SD-03, SD-04, SD-06, SD-07; 06 §9; `docs/architecture/data-model.md`; ADR-0002; DLT-008, 013, 016, 023 a 028, 034 a 037 |

Marcas: [SUPUESTO] decisión sin respaldo del diseño; «Pregunta abierta:» decide el responsable del producto. Cada decisión de detalle cita su paso del método (AUD-F0-09): **P1** maestro o delta activo, **P2** documentación oficial con fuente, **P3** ADR. Las cifras llevan MEDIDO, CALCULADO o ESTIMADO.

## 1. Requisitos

**Historias por rol.**
- Como `user`, quiero ver la condición actual de un espacio con la edad de cada dato para decidir si voy ahora (RF-07, F-01).
- Como `operator`, quiero fijar el polígono de mis espacios y la ubicación de sus nodos, cambiar la configuración de un nodo y enviarle órdenes con confirmación (DLT-035, RF-04, RF-05, F-06).
- Como `admin`, quiero crear una flota emulada, aplicar escenarios y fallas y ver su efecto en la plataforma (RF-29, FE-63).

**Requisitos (EARS), agrupados por lote de F1.** Cada R# indica entre corchetes los IDs que traza.

*LOTE-F1-01 · contratos*
- **R1.** Cuando un `operator` o `admin` con alcance sobre el espacio envía `PUT /api/v1/spaces/{space_id}/boundary` con `expected_version` igual a `boundary_version`, el sistema debe guardar el polígono, subir `boundary_version` en 1 y registrar la geometría anterior en `audit_log`; si la versión no coincide debe responder 409 y si el polígono se autointersecta, 422. [DLT-035, FE-104, 02 §3.2]
- **R2.** Cuando un `operator` o `admin` envía `PUT /api/v1/spaces/{space_id}/nodes/{node_id}/location`, el sistema debe guardar `{lat, lon}` en `node_assignment`; si el nodo no está asignado al espacio debe responder 404 y si cae lejos del polígono, 422. [DLT-035, D-28]
- **R3.** Cuando se publica la versión del contrato de F1, el sistema debe exponer bajo `/api/v1/spaces/{space_id}/…` las rutas espejo de tareas programadas, configuración, órdenes, vista instantánea y despliegues de modelo, y marcar las rutas globales equivalentes con `x-roles: [admin]`. [DLT-036, D-11]
- **R4.** Cuando un recurso pedido pertenece a un espacio no visible para quien llama, o un recurso hijo pertenece a otro espacio, el sistema debe responder 404; cuando el espacio es visible pero la acción está fuera del alcance del rol, 403. [DLT-037, INV-05, D-11]
- **R5.** Cuando cambia el contrato dentro de `v1`, el cambio debe ser aditivo (sin quitar rutas, campos ni valores de enumeración y sin volver obligatorio un campo opcional). [SPEC-002 R13, CP-01]
- **R6.** Cuando se crea un espacio, el sistema debe asignarle un `slug` opaco y aleatorio que no derive del nombre ni del identificador. [tech-debt n.º 2, FE-41]
- **R7.** Cuando se da de alta un nodo, la base debe exigir `thing_name = node_id::text` (`ck_node_thing_name`). [INV-06, D-20]

*LOTE-F1-02 · esquema*
- **R8.** Cuando arranca el núcleo contra una base vacía, el sistema debe aplicar las migraciones por módulo con Flyway (ADR-0002) y dejar el esquema con las claves naturales y `UNIQUE (node_id, msg_id)` que exige INV-02, y las restricciones de DLT-035 y R7. [SD-07, D-04, INV-02, INV-18]
- **R37.** Antes de la primera migración de cada entorno, un *bootstrap* idempotente ejecutado por el usuario administrativo debe crear las extensiones `btree_gist`, `pg_partman` y `pg_cron` y los roles `spazia_owner` y `spazia_app`, sin contraseñas en el repositorio; las migraciones deben dejar a `spazia_app` sin DDL y solo con `SELECT` e `INSERT` sobre `app_log` y `audit_log`. [D-04, ADR-0002, data-model §1]
- **R38.** Cuando se crea una tabla particionada, la migración debe dejar particiones desde el intervalo que contiene `now() − retención` hasta el `premake` de data-model §5, sin partición por defecto, con la retención en `partman.part_config` y el mantenimiento horario agendado en `pg_cron`. [D-04, D-18, 06 §9 (`backfill`)]
- **R39.** Mientras una tabla sin particionar tenga retención (data-model §5, DLT-025), su módulo dueño debe purgarla con un procedimiento que borra en lotes de ≤ 1000 filas con `COMMIT` entre lotes, agendado en `pg_cron`. [D-04, DLT-025]
- **R40.** Cuando se aplican las migraciones, el catálogo `variable_catalog` debe quedar con las variables por defecto de RF-01 (`temperature`, `relative_humidity`, `uv_index`) y `occupancy`, cargadas por una migración repetible con *upsert* por `code` y sin datos de lugares, espacios, nodos ni personas. [RF-01, 06 §9, DLT-027]
- **R41.** Cuando se inserta en `node_event`, la base debe exigir que `kind` pertenezca al `enum` de `code` de `event.v1` si `message_type = 'event'` y al de `state` de `ack.v1` si es `'ack'` (`ck_node_event_kind`). [CAMBIO-004, INV-02]
- **R42.** Mientras corren las pruebas de esquema, cada clase de prueba debe usar su propia base creada desde una plantilla ya migrada, sin `TRUNCATE` compartido. [X-21]
- **R43.** Antes de migrar `prod`, debe existir un procedimiento de volcado previo y restauración que compare conteos por tabla. [RNF-08 (a), ADR-0002 §4, DLT-013]
- **R44.** Cuando un cambio añade o edita migraciones, la CI debe rechazar las que muten `audit_log` (`UPDATE`, `DELETE`, `TRUNCATE`, `DETACH`, `DROP`) y comprobar una sola `V1_*` por módulo en el orden de data-model §8. [SPEC-001 R11 (d), ADR-0002 §7]

*LOTE-F1-03 · infraestructura de `prod`*
- **R9.** Cuando se aplica la IaC, el sistema debe crear la regla de Basic Ingest `tesis_spazia_<env>_ingest` con `WHERE clientid() = topic(2)`, la cola estándar con su cola de fallidos (retención 14 días, `maxReceiveCount` 5, alarma con 1 mensaje) y la política IoT por nombre del *Thing*. [D-05, D-20, INV-06, RNF-12]
- **R10.** Mientras el entorno esté desplegado, la API solo debe alcanzarse por CloudFront (lista de prefijos más cabecera secreta), la base nunca desde Internet y la instancia sin estado propio. [D-13, D-03, INV-13, INV-14]

*LOTE-F1-04 · ingesta*
- **R11.** Mientras el núcleo esté sano, el consumidor debe leer la cola con sondeo largo de 20 s, lotes de 10 y visibilidad de 60 s, y borrar cada mensaje solo después de confirmar su transacción. [D-05, INV-01]
- **R12.** Cuando llega un mensaje repetido (reentrega MQTT, reintento de cola o reenvío de la cola local), el sistema debe registrarlo una sola vez; si la fila guardada tiene `ts_skewed` y la nueva no, debe reemplazarla. [INV-02, RNF-06, RF-03, DLT-023]
- **R13.** Cuando la marca de tiempo del nodo difiere más de 120 s de `received_at`, el sistema debe guardar la fila con `ts_skewed = true`. [D-05]
- **R14.** Cuando un mensaje no valida contra su esquema, el sistema debe rechazarlo con su motivo en registro y métrica, sin reintentarlo; cuando falla una dependencia (base caída), el circuito debe abrirse y suspender el sondeo sin borrar mensajes. [D-05, INV-01, ADR-0004]
- **R15.** Cuando un mensaje trae `backfill` o tiene más de 2 periodos de antigüedad, el sistema debe guardarlo sin abrir alertas ni emitir en vivo. [D-05]
- **R16.** Cuando un minuto del horario activo no tiene lecturas de una variable, el sistema debe guardar una marca de falta y nunca un cero; cada agregado lleva su número de lecturas. [RF-01, INV-03, RNF-05, CP-04]
- **R17.** Cuando un `admin` agrega o quita una variable del catálogo de un espacio, la ingesta, el panel y las series deben reflejarlo sin cambiar código. [FE-82, RF-01]
- **R18.** El espacio de cada mensaje debe resolverse en el servidor desde `node_assignment`, nunca desde el mensaje. [INV-06, D-11]

*LOTE-F1-05 · lectura y tiempo real*
- **R19.** Cuando se consulta la condición actual, el sistema debe devolver cada valor con su edad calculada en el servidor desde la marca del minuto y «sin dato» si supera 2 periodos. [RF-07, INV-03, RNF-01]
- **R20.** Cuando se consulta una serie de cualquier rango, el sistema debe responder con ≤ 500 puntos por serie. [RF-08]
- **R21.** Cuando cambia un dato de un espacio, el sistema debe emitirlo por `GET /api/v1/stream` con p95 ≤ 3 s desde la ingesta: NOTIFY solo con la clave, oyente fuera del *pool*, latido cada 15 s, `resync` si no llega nada en 45 s, `Last-Event-ID` = versión de fila, `Cache-Control: no-store` y `retry` aleatorio de 2 a 5 s. [D-08, RNF-03, SD-03]
- **R22.** Si el navegador no sostiene SSE, el cliente debe sondear cada 30 s con `ETag`. [D-08]
- **R23.** Cuando cambia la ocupación, el sistema debe calcular el nivel con umbrales 0,4 y 0,8 de la capacidad e histéresis 0,05. [RF-14]

*LOTE-F1-06 · dispositivos en el núcleo*
- **R24.** Cuando un `operator` cambia la configuración, el sistema debe escribir el *Shadow* `config` (≤ 8 KB, validado con `node-config/2`) y mostrar la diferencia hasta `reported = desired`, con p95 ≤ 5 s con el nodo en línea. [RF-04, RNF-04, D-07, RS-02, F-06]
- **R25.** Cuando se emite una orden, el sistema debe recorrer `created → sent → received → executing → succeeded|failed|expired`, con estado monótono y final único, reenviar a lo sumo 3 veces con el mismo `command_id` y fijar `expires_at` por defecto en 60 s (interactiva) o 300 s (mantenimiento). [RF-05, INV-08, D-07, SD-04, DLT-016, CP-16]
- **R26.** Cuando un nodo pasa 660 s sin latido, el sistema debe marcarlo «fuera de línea»; los eventos de presencia solo sirven de indicio. [RF-06, D-05]
- **R27.** Cuando un nodo supera 5 msg/s, el sistema debe ponerlo en cuarentena; con 100 msg/s durante 10 s debe cortarlo deshabilitando su certificado por la API, con a lo sumo 1 nodo por hora en automático. [INV-15, DLT-028, CP-18]
- **R28.** Cuando llegan eventos o confirmaciones, el sistema debe deduplicarlos por `msg_id` (UUIDv7) y guardar la telemetría del nodo 30 días. [INV-02, RF-06, FE-101]

*LOTE-F1-07 · agente `spazia_node`*
- **R29.** Mientras el enlace esté caído, el agente debe encolar en SQLite (WAL, un solo escritor) hasta 7 días y emitir `queue_high`; al reconectar debe entregar el 100 % sin exceder los límites de publicación. [INV-01, RNF-07, D-06, F-01]
- **R30.** El agente debe usar MQTT 5 con TLS mutuo, `keep-alive` 60 s, sesión persistente de 1 h, QoS 1, reconexión de 1 a 120 s con *jitter* y ≤ 10 mensajes en vuelo. [D-05, D-06, ADR-0005]
- **R31.** El agente debe publicar lecturas cada 60 s en horario activo y 300 s en reposo (`idle_every_s`), ocupación cada 60 s y al cambiar de nivel, y latido cada 300 s, con ≥ 80 % menos mensajes que el envío por lectura. [D-05, DLT-034, RNF-16]
- **R32.** Cuando recibe una orden, el agente debe ejecutarla a lo sumo una vez (guarda los `command_id` atendidos 7 días) y nunca después de `expires_at`. [INV-08, D-07]
- **R33.** El agente no debe guardar ni transmitir imágenes en operación; el conteo solo envía números. [INV-07, RNF-14, RF-02]
- **R34.** El agente debe acceder al hardware por cinco interfaces (sensor ambiental, pantalla, zumbador, fuente de conteo, reloj), cada una con controlador real y simulado, reportar `capabilities` y `mount` en el *Shadow* y respetar RNF-15. [D-06, D-28, RNF-15]

*LOTE-F1-08 · emulador y alta de *things**
- **R35.** Cuando un `admin` crea una flota de N nodos desde la interfaz del emulador, el sistema debe lanzar N instancias del mismo agente con controladores simulados y permitir escenarios, fallas inyectadas, reloj de 1× a 60× y la réplica de la pantalla. [FE-63, RF-29, 02 §8.4, D-06, SD-05]
- **R36.** Cuando se da de alta un nodo, el aprovisionamiento debe ser idempotente y crear *Thing*, certificado único y política propia. [D-20, RNF-12, CP-19, 06 §9]

**Criterios de aceptación.**
- **R1.** Dado un espacio con `boundary_version = 3`, cuando el `operator` asignado envía `expected_version = 3`, entonces responde 200 con `boundary_version = 4`; con `expected_version = 2`, 409; con un polígono en forma de ocho, 422.
- **R2.** Dado un nodo no asignado al espacio, cuando se envía su ubicación, entonces 404; dado uno asignado con un punto lejos del polígono, entonces 422.
- **R3.** Dado el contrato, cuando CP-01 lo recorre, entonces cada ruta espejo existe con `x-roles` que incluye `operator` y cada ruta global equivalente tiene `x-roles: [admin]`.
- **R4.** Dado un `operator` de A, cuando pide un recurso de B, entonces 404; cuando pide en A una acción reservada a `admin`, entonces 403.
- **R5.** Dado el contrato de `main` y el de la rama, cuando corre la comprobación de compatibilidad, entonces no informa cambios incompatibles.
- **R6.** Dados 1000 espacios creados, entonces ningún `slug` contiene el nombre ni el `space_id` y no hay colisiones.
- **R7.** Dado un alta con `thing_name ≠ node_id`, entonces la base la rechaza.
- **R8.** Dada una base vacía, cuando arranca el núcleo, entonces Flyway aplica todas las migraciones y una inserción repetida con el mismo `(node_id, msg_id)` deja 1 fila.
- **R37.** Dado un volumen nuevo, cuando el *bootstrap* corre dos veces, entonces no falla y existen los dos roles y las tres extensiones; `spazia_app` recibe `42501` al intentar `CREATE TABLE`, `UPDATE audit_log` o `DELETE FROM app_log`.
- **R38.** Dada una tabla de data-model §5, entonces su partición más antigua cubre `now() − retención`, existen `premake` particiones futuras, no hay partición por defecto, una fila fuera de rango se rechaza y `cron.job` contiene el mantenimiento horario.
- **R39.** Dadas 2500 filas vencidas y 10 vigentes en una tabla con purga, cuando corre su procedimiento, entonces quedan 0 vencidas y 10 vigentes, ningún lote borra más de 1000 filas y `uq_node_event_node_msg` sigue rechazando el duplicado de una fila vigente.
- **R40.** Dada una base migrada dos veces (la repetible vuelve a correr), entonces `variable_catalog` tiene una fila por `code` de R40 con el mismo `variable_id`.
- **R41.** Dado un `event` con `kind` fuera del `enum` o un `ack` con `kind = 'node_started'`, entonces la base lo rechaza con `23514`.
- **R42.** Dadas dos clases que insertan la misma fila en paralelo, entonces ambas pasan y ninguna ve las filas de la otra.
- **R43.** Dado un volcado de la base local con datos, cuando se restaura en una base nueva según el runbook, entonces los conteos por tabla son iguales.
- **R44.** Dada una migración nueva con `DELETE FROM audit_log` o dos `V1_*` en un módulo, entonces el control de la CI falla.
- **R9.** Dado un nodo A, cuando publica en el tópico de B, entonces la regla no lo entrega a la cola (0 publicaciones aceptadas fuera de su ámbito).
- **R10.** Dada la instancia, cuando se la llama sin la cabecera secreta o fuera de la lista de prefijos, entonces no responde; destruirla no pierde datos.
- **R11 y R14.** Dada la base caída 10 min, cuando vuelve, entonces 0 mensajes perdidos y el circuito se cierra solo; un mensaje inválido no vuelve a la cola.
- **R12.** Dados 1000 mensajes enviados 3 veces cada uno, entonces la base tiene 1000 filas (duplicados = 0).
- **R13 y R12.** Dada una fila con `ts_skewed`, cuando llega la misma clave sin desfase, entonces queda la corregida.
- **R15.** Dado un mensaje con `backfill`, entonces no abre alerta ni sale por SSE.
- **R16.** Dado un minuto sin lecturas de humedad, entonces la serie muestra «sin dato», nunca 0.
- **R17.** Dada una variable nueva en el catálogo, cuando llegan lecturas suyas, entonces aparecen en la condición actual sin desplegar código.
- **R18.** Dado un mensaje que declara otro `space_id`, entonces se guarda en el espacio de la asignación.
- **R19.** Dado un valor de hace 3 periodos, entonces la respuesta indica «sin dato» y su edad.
- **R20.** Dado un rango de 1 año, entonces cada serie trae ≤ 500 puntos.
- **R21.** Dada una lectura ingerida, entonces el navegador la recibe con p95 ≤ 3 s (MEDIDO en LOTE-F1-11); tras 45 s sin eventos recibe `resync`.
- **R22.** Dado SSE bloqueado, entonces el cliente sondea cada 30 s y recibe 304 si nada cambió.
- **R23.** Dada una ocupación que oscila en 0,79–0,81 de la capacidad, entonces el nivel no cambia en cada lectura.
- **R24.** Dado un nodo en línea, cuando se cambia su configuración, entonces `reported = desired` con p95 ≤ 5 s; un documento de 9 KB se rechaza.
- **R25.** Dada una orden reenviada 3 veces, entonces el nodo la ejecuta 1 vez; dada una vencida, termina en `expired` sin ejecutarse.
- **R26.** Dado un nodo silencioso 661 s, entonces figura «fuera de línea».
- **R27.** Dado un nodo que publica 120 msg/s durante 10 s, entonces queda cortado y hay 1 registro de auditoría; un segundo nodo en la misma hora solo genera alerta.
- **R28.** Dado un evento repetido con el mismo `msg_id`, entonces hay 1 fila.
- **R29.** Dado un corte de 24 h, cuando vuelve el enlace, entonces llegan el 100 % de los agregados y conteos y no se superan los límites de publicación.
- **R30.** Dado el broker caído, entonces los reintentos se espacian de 1 a 120 s con *jitter*.
- **R31.** Dado un día emulado, entonces los mensajes son ≤ 20 % de los del envío por lectura (CALCULADO en la prueba).
- **R32.** Igual que R25, del lado del nodo, con reinicio del agente entre envíos.
- **R33.** Dada una jornada de conteo, entonces 0 imágenes en disco y en tópicos.
- **R34.** Dado el agente con controladores simulados, entonces el *Shadow* reporta `capabilities` y `mount`; CPU ≤ 10 % y RSS ≤ 150 MB [SUPUESTO; se ajusta con PV-09].
- **R35.** Dada la interfaz del emulador, cuando se crean 3 nodos y se inyecta «desconexión», entonces la consola los muestra «fuera de línea» tras 660 s y al volver se entrega la cola.
- **R36.** Dado el script ejecutado dos veces, entonces no duplica *things* ni certificados.

**Fuera de alcance.** Alertas y notificaciones (F2), conteo con visión real y calibración (F3, PV-09), asistente, reservas y estadísticas; vistas del panel y de la consola (LOTE-F1-09 y 10, con su propia SPEC o ampliación de SPEC-004); medición en la nube (LOTE-F1-11).

## 2. Diseño

- **Contratos.** `contracts/openapi/spazia-api.openapi.yaml` sube de versión menor con DLT-035 (`SpaceBoundaryWrite`, `NodeLocation`, `Space.boundary_version` readOnly, `Node.location`), DLT-036 (rutas espejo y globales a `[admin]`) y respuestas 404/403 de DLT-037 (P1). `contracts/mqtt/` y `contracts/shadow/node-config/2` sin cambios en LOTE-F1-01; los esquemas que falten los propone el lote que los usa, por `procesos/cambio.md`. `frontend/src/api/schema.d.ts` se regenera con `openapi-typescript` (ADR-0003, P3).
- **Módulos.** Spring Modulith con 16 módulos (DLT-026, P1). `devices` lee SQS y entrega por el SPI `NodeMessageHandler` a `telemetry` y `occupancy` en la misma transacción; `scheduling` publica las rutas espejo de tareas; `devices` las de configuración, órdenes, vistas y despliegues. `docs/architecture/modules.md` L22 y L28 se actualizan.
- **Datos y migraciones.** Flyway por módulo (ADR-0002, P3). Lecturas en formato largo por espacio, variable y minuto (03 §5, P1); `UNIQUE (node_id, msg_id)` y `ON CONFLICT DO NOTHING`, salvo la sustitución de `ts_skewed` de DLT-023 (P1); columnas y CHECK de DLT-035; `ck_node_thing_name`; `slug` de 10 caracteres base32 de un generador criptográfico con `uq_space_slug` [SUPUESTO; la longitud da 2^50 combinaciones (CALCULADO), suficiente para no adivinarse].
- **Eventos.** Tras el *commit* de la ingesta, NOTIFY con la clave (`space_id`, tipo, versión); el oyente SSE agrupa `current` por espacio. Decisión: primer evento inmediato y ventanas de 1 s (SD-03, P1) en lugar de los 5 s de D-08, porque SD-03 es posterior y más estricto con RNF-03.
- **Seguridad por rol y espacio.** Autorización única en el servidor contra `space_assignment` (D-11, P1). Política IoT por nombre del *Thing* y `clientid() = topic(2)` (INV-06, P1). Publicación de órdenes por la API HTTPS de IoT Data con el rol de la instancia (D-07, P1). Sin NAT; la instancia sale por los *endpoints* que fija D-13.
- **Observabilidad.** Métricas: edad del dato p95 por espacio, mensajes rechazados por motivo, estado del circuito, profundidad de la cola y de la de fallidos, duplicados descartados, nodos fuera de línea, nodos en cuarentena, latencia ingesta→SSE. Alarma de la cola de fallidos con 1 mensaje (D-05, P1). Registro estructurado sin datos personales.
- **Decisiones con ADR.** ADR-0004 (cliente de SQS y circuito; propuesto), ADR-0005 (biblioteca MQTT 5 del agente; propuesto).
- **Decisión: la interfaz del emulador la sirve el propio proceso del emulador** (`python -m spazia_node.emulator --ui`, solo en `localhost` o en la red de la instancia de pruebas), enlazada desde `/ops/devices` cuando el entorno la declara. Motivo: 02 §8.4 la pide web y D-06 hace del emulador el mismo agente con controladores simulados (P1); servirla desde el núcleo metería en `prod` un control de flota que no es del producto. No exige ADR porque no cambia fronteras del núcleo. [SUPUESTO: `aiohttp` o la biblioteca estándar; la elige `dev-edge` en LOTE-F1-08 citando P2.]
- **Discrepancias entre maestros resueltas.** (a) Vigencias de órdenes: rige SD-04 vía DLT-016 (60 s y 300 s) frente a los 60 y 120 s de D-07 (P1). (b) DLT-035 dice 403 para el `operator` de A que escribe en B; DLT-037 (posterior, en vigor por CFL-036) da 404 si B no es visible: rige DLT-037 y la prueba de R4 lo fija.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | DLT-035 y DLT-036 en OpenAPI; `modules.md`; `data-model.md` (columnas, CHECK, `slug`) | R1–R7 | CP-01, CP-02, compatibilidad R13 |
| T2 | Regenerar `schema.d.ts` | R1–R3 | `npm run lint && npm test` |
| T3 | Migración inicial por módulo, *bootstrap*, purga, semillas técnicas, runbook de volcado y controles de la CI (contrato de LOTE-F1-02) | R6 (generador), R8, R37–R44; SPEC-001 R1–R5, R7–R11 (b–d), R13, R16, R17 | prueba de esquema con Testcontainers; EXPLAIN de AP-01, 03, 04, 06, 07, 08, 16 |
| T4 | IaC: regla, colas, política IoT, perímetro | R9, R10 | `tofu validate`; PV-07 (b), (h), (j) |
| T5 | Consumidor de SQS con circuito; validación; deduplicación | R11–R15, R18 | reentrega ×3 = 1 fila; base caída 10 min |
| T6 | Agregados por minuto y catálogo enchufable | R16, R17 | CP-04; variable nueva sin código |
| T7 | Condición actual, series y nivel de ocupación | R19, R20, R23 | edad y «sin dato»; ≤ 500 puntos |
| T8 | SSE y respaldo con `ETag` | R21, R22 | `resync` a 45 s; p95 ≤ 3 s |
| T9 | *Shadow* `config` y ciclo de órdenes | R24, R25 | CP-15, CP-16 |
| T10 | Latido, eventos, telemetría y cuarentena | R26–R28 | CP-18; 661 s → fuera de línea |
| T11 | Agente: cola local, MQTT 5, HAL, órdenes | R29–R34 | corte de 24 h; orden repetida |
| T12 | Emulador web y aprovisionamiento idempotente | R35, R36 | CP-19; script ×2 |

## 4. Verificación

- **Comandos.** `python -X utf8 scripts/ci/validate_contracts.py`; `node --experimental-strip-types --test tools/acceptance/contracts/*.spec.ts` (CP-01); `./mvnw -B -ntp verify`; `npm run lint && npm test`; `python -m pytest -q` en `edge/`; `python -m spazia_node.emulator --nodes 3 --minutes 5 --out out/`; `tofu validate` por raíz.
- **Resultado esperado.** Todos en verde; compatibilidad sin cambios incompatibles; duplicados = 0.
- **Filas de evidencia previstas.** EV de duplicados = 0 (RNF-06), edad del dato p95 (RNF-01, PV-01 preliminar), ingesta→navegador p95 (RNF-03), `reported = desired` p95 (RNF-04), corte de 24 h (RNF-07), reducción de mensajes (RNF-16); se numeran al registrarse en LOTE-F1-11.
- **Capturas previstas.** FIG de la interfaz del emulador (`admin`, 1280 px, claro y oscuro) en LOTE-F1-08; las del panel y la consola, en sus lotes.

## 5. Antecedente en el prototipo

Se toman lecciones, no código: X-01 (deduplicar en destino, no confiar en QoS), X-04 y X-09 (cola local que sobrevive a reinicios), X-19 (edad del dato en el servidor). Ningún archivo del *frontend* del MVP se importa en esta SPEC; las importaciones de la consola (DLT-029) se registran en LOTE-F1-10.

## 6. Riesgos

- **Edad del dato cerca del límite** (presupuesto p95 ≈ 119 s frente a 150 s, ESTIMADO en D-05). Mitigación: medir por tramo en LOTE-F1-11; probabilidad media, impacto alto.
- **Circuito mal calibrado** que suspende el sondeo ante fallas transitorias. Mitigación: umbrales en configuración y prueba con base caída (ADR-0004).
- **SDK de IoT para Python** con soporte de MQTT 5 [NO VERIFICADO en esta SPEC]; ADR-0005 fija la condición de cambio.
- **Tolerancia «junto al polígono»** de R2: la fija la SPEC de FE-104 (DLT-035); hasta entonces el 422 se prueba con un punto claramente lejano [SUPUESTO].
- **`pg_partman` en RDS** (5.4.3 según D-04, 5.5.1 en local) y `cron.database_name` del grupo de parámetros: la llamada a `create_parent` debe valer en ambas versiones [NO VERIFICADO; LOTE-F1-02 tarea 1 y LOTE-F1-03]. Probabilidad media, impacto alto (el esquema no se aplicaría en `prod`).
- **Purga por `pg_cron` frente al tipo `purge` de `scheduled_task`** (DLT-017): ambos llaman al mismo procedimiento [SUPUESTO]; se confirma al especificar `scheduling`.
- Pregunta abierta: ninguna. Sin [NECESITA ACLARACIÓN].

## 7. Adenda (contratos de LOTE-F1-04 a 08, 2026-11-25)

Requisitos que los contratos de lote necesitaron y la SPEC no tenía; no cambian ningún criterio previo.

- **R45.** Cuando llega un mensaje `kind = presence` (tópico de presencia del ciclo de vida de IoT Core) a la cola de ingesta, el núcleo debe guardarlo como indicio monótono en `node.presence_event` y `node.presence_at` sin cambiar el estado de enlace (que decide R48). [03 D-06, RF-06; contrato `presence.v1` en LOTE-F1-04]
- **R46.** El núcleo debe medir la tasa por nodo con el reloj de `received_at`, de modo que una cola local entregada tras un corte con `ts` espaciados 60 s no dispare la cuarentena; por encima de 5 msg/s el nodo pasa a `quarantined` y el exceso se descarta con motivo `rate_limited`; con 100 msg/s sostenidos 10 s pasa a `cut` (certificado desactivado) con una fila de auditoría, como máximo una por hora. [INV-15, DLT-028, CP-39]
- **R47.** Cuando el núcleo rechaza un mensaje, debe usar uno de los motivos cerrados `schema_invalid`, `unknown_node`, `unassigned_node`, `partition_out_of_range`, `variable_not_enabled`, `value_out_of_range`, `rate_limited`, con registro estructurado y métrica por motivo. [RF-05, RNF-13]
- **R48.** El núcleo debe mantener `node.link_state` (`online`/`offline`) con una sola transición a `offline` cuando pasan 660 s sin mensajes ni latidos, y una sola de vuelta a `online` con el primer mensaje posterior; cada transición emite un evento deduplicado. [RF-06, R35]

Criterios de aceptación de la adenda:
- **R45.** Dado un `presence` con `ts` anterior al guardado, entonces `node.presence_at` no retrocede y `link_state` no cambia.
- **R46.** Dados 600 mensajes de backlog con `ts` cada 60 s recibidos a 4 msg/s, entonces el nodo sigue `active`; dados 6 msg/s durante 5 s, entonces pasa a `quarantined`.
- **R47.** Dado un mensaje de cada motivo, entonces cada uno aparece en la métrica con su motivo y ninguno escribe telemetría.
- **R48.** Dado un nodo callado 660 s, entonces hay exactamente un evento `offline`; al volver, exactamente uno `online`.

Nota de trazabilidad: R27 y `escenarios.md` citan CP-18 para la cuarentena; el criterio que corresponde a INV-15 es CP-39 (CP-18 es la telemetría del nodo). La corrección del documento de escenarios va por `procesos/cambio.md`.
