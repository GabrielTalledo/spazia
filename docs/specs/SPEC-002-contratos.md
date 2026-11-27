# SPEC-002 · Contratos v1 entre el nodo, la nube y los clientes de la API

| Campo | Valor |
|---|---|
| **Fase** | F0 |
| **Estado** | borrador |
| **FE** | FE-55, FE-56, FE-57, FE-65, FE-66 (nodo y órdenes), FE-83 (dominios), FE-87 (API pública) |
| **RF** | RF-03, RF-09, RF-17 (herramientas T-01..T-21), RF-22 |
| **RNF** | RNF-13, RNF-19, RNF-20, RNF-22 |
| **D** | D-05, D-07, D-08, D-09, D-10, D-16, D-23 |
| **INV** | INV-02, INV-03, INV-05, INV-06, INV-08 |
| **PV/CP** | CP-01 · CP-02 |
| **SD** | SD-03, SD-04 |
| **Deltas activos** | DLT-016, DLT-017, DLT-019, DLT-020, DLT-022 (aceptados); DLT-023 (propuesto, solo lectura); DLT-034 a DLT-037 (propuestos; DLT-035 y DLT-036 sin aplicar) |
| **Fuentes leídas íntegras** | 02 §3.1–§3.2 (matriz rol × operación), §7.1, §8, RF-03, RNF-20, RNF-22; 03 D-05, D-07, D-08, D-09, D-23, §13 e invariantes; 04 §4.2.1–§4.2.3 y Anexo 04-A (CP-01, CP-02); SD-03, SD-04; X-02, X-12; CFL-003, CFL-022, CFL-023 |

Marcas: [SUPUESTO] decide sin respaldo directo del diseño (paso N: origen, según «Método de las decisiones de detalle»); las cifras llevan MEDIDO, CALCULADO o ESTIMADO.

## 1. Requisitos

**Historias por rol.**
- Como `admin`, quiero que todo mensaje del nodo tenga un esquema versionado para rechazar en la ingesta lo que no cumple y depurar con un identificador único por mensaje.
- Como `operator`, quiero enviar órdenes a un nodo con una vigencia clara y ver su estado (creada, enviada, recibida, en ejecución, terminada, fallida o vencida).
- Como `user`, quiero que un dato ausente se muestre como ausente y nunca como cero.
- Como cliente de integración (`api_client`), quiero una API pública de solo lectura con datos agregados, errores normalizados y cuota conocida.

**Requisitos.**
- **R1 (sobre).** Cuando el nodo publica cualquier mensaje, el sistema debe exigir un sobre plano con `v`, `msg_id` (UUIDv7), `sent_at`, `config_version`, `reason` restringido por tipo (DLT-034: `readings` solo `periodic` o `backfill` según D-05; `occupancy` además `on_change`; `event` `on_change`; `ack` `on_demand`) y `traceparent` opcional con formato W3C, admitir campos desconocidos (X-02) y rechazar `space_id`, `node_id`, `kind` y `received_at` en el cuerpo (INV-06).
- **R2 (lecturas).** Cuando llega un `readings`, el sistema debe validar por variable `n`, `mean`, `min` y `max`, con `mean`, `min` y `max` nulos si `n = 0` (INV-03).
- **R3 (ocupación).** Cuando llega un `occupancy`, el sistema debe exigir `count` nulo si y solo si la calidad es `skipped` o `error` (INV-03).
- **R4 (latido, evento y acuse).** Cuando llega un `heartbeat`, un `event` o un `ack`, el sistema debe validarlo contra su esquema; el acuse lleva `command_id`, `state`, `code`, `detail` y su `msg_id`; `code` es obligatorio en `failed` y puede ser nulo en `expired`, porque el núcleo también fija ese estado al vencer la orden (D-07).
- **R5 (configuración).** Cuando la nube publica la configuración deseada, el sistema debe usar `node-config/2` por el *Shadow*, con tamaño ≤ 8 KB y periodo de publicación configurable desde 30 s (OC-01 y PV-11 evalúan 30, 45, 60, 120 y 300 s sin cambiar código), y aceptar los documentos reales del *Shadow* (`desired`, `reported`, `delta`, `metadata`, `version`, `timestamp`).
- **R6 (órdenes).** Cuando se crea una orden, el sistema debe tomar su tipo, clase y roles del catálogo de órdenes; la vigencia es 60 s para la clase interactiva y 300 s para la de mantenimiento (DLT-016, SD-04); `attempt` ≤ 4; `update_config` es solo un aviso con la versión deseada y nunca lleva el cuerpo de la configuración (CFL-003). Los roles siguen la matriz 02 §3.2: toda orden del nodo es de `operator` en sus nodos y de `admin` (FE-56); desplegar o revertir un modelo aprobado, de `operator` y `admin` (FE-65); `update_agent`, solo de `admin` (FE-57). El documento de *Job* lleva un manifiesto firmado con destino, SHA-256 y un contador monótono que el nodo no acepta reducir, y los pesos en NCNN (D-07).
- **R7 (AsyncAPI).** Cuando se documentan los tópicos, el sistema debe describir en AsyncAPI 3 los cinco canales de *Basic Ingest* `$aws/rules/tesis_spazia_<env>_ingest/v1/{node_id}/{kind}` y el canal de órdenes `tesis-spazia/<env>/v1/{node_id}/commands`, con cargas que referencian los esquemas.
- **R8 (tamaños).** Cuando se valida un documento, el sistema debe rechazar un *Shadow* > 8 KB, un documento de *Job* > 32 768 B y un mensaje MQTT > 128 KB.
- **R9 (API del núcleo).** Cuando se define una operación de `/api/v1`, el contrato debe declarar respuestas 400, 403 y 404 en `application/problem+json` (RFC 9457) con `correlation_id` obligatorio (X-12, RNF-20), y 401 en toda ruta con sesión. Fuera de alcance rige DLT-037 (CFL-036): 404 si el espacio no existe o no es visible para el rol (`draft` o `archived` si no es `admin`) o si el recurso hijo no pertenece al espacio de la ruta, sin revelar si existe en otro; 403 si el espacio es visible pero la operación queda fuera del alcance del rol (DLT-017, SPEC-003 R14). Ninguna ruta de datos admite acceso sin sesión (INV-05, D-09, matriz 02 §3.2): las únicas operaciones sin sesión son `GET /auth/login` y `GET /auth/callback` (ingreso OIDC de Google con PKCE, en la raíz) y `GET /api/v1/health`, que no devuelve datos. No hay registro ni contraseña; el TOTP del `admin` es un paso posterior al callback y el cierre de sesión borra la sesión en la base (D-09, RNF-13).
- **R10 (API pública).** Cuando se define `/api/public/v1`, el contrato debe exponer solo `GET` de datos agregados, autenticación por clave de cliente, alcances `space:read` y `aggregates:read`, y respuestas 400, 401, 403, 404 y 429 en RFC 9457 (D-23, RF-22).
- **R11 (SSE).** Cuando se abre `/api/v1/stream` (siempre con sesión) o se envía un mensaje al asistente, el contrato debe declarar `text/event-stream`, los tipos de evento (`state`, `alert`, `command`, `heartbeat` cada 15 s, `resync`) y la reanudación con `Last-Event-ID` (D-08, CFL-023); el asistente emite el primer evento de inmediato y agrupa los siguientes en ventanas de 1 s (SD-03).
- **R12 (herramientas).** Cuando se define una herramienta T-01..T-21, el contrato debe declarar su esquema de entrada y su esquema de salida, con estadísticos nulos cuando no hay datos (INV-03).
- **R13 (compatibilidad).** Cuando cambia un contrato dentro de v1, el sistema debe rechazar el cambio no aditivo (esquema retirado, propiedad quitada, requerido nuevo, valor de enumeración quitado u operación HTTP quitada, en los JSON Schema y en los componentes del OpenAPI); un cambio no aditivo exige versión mayor nueva y ADR (RNF-22).
- **R15 (rutas de la matriz).** Cuando la matriz 02 §3.2 o el catálogo fijan una operación, el contrato debe declararla: cerrar alerta; editar textos de recomendaciones; registros de la aplicación (`operator` solo de sus espacios) y costos; configuración y topes de la IA; dominios permitidos; y trabajos de flota con `update_agent` por etapas con aborto si falla ≥ 10 % del grupo (FE-57).
- **R16 (*webhook* firmado).** Cuando la plataforma notifica a un tercero, el contrato debe fijar un evento CloudEvents 1.0 con identificador de idempotencia y firma HMAC-SHA256 en cabecera (RF-22, D-23).
- **R14 (arnés CP-01).** Cuando se ejecuta el arnés de contratos, debe validar cada ejemplo válido, rechazar cada inválido, comprobar R6, R8–R13, R15 y R16 y terminar con código distinto de 0 ante cualquier hallazgo.

**Criterios de aceptación.**
- **R1.** Dado un mensaje válido con un campo extra desconocido, cuando se valida, entonces se acepta; dado uno con `space_id` o `node_id` en el cuerpo, entonces se rechaza.
- **R2.** Dado un `readings` con `n = 0` y `mean = 0`, cuando se valida, entonces se rechaza; con `n = 0` y nulos, se acepta.
- **R3.** Dado un `occupancy` con calidad `skipped` y `count = 0`, o con calidad `ok` y `count` nulo, cuando se valida, entonces se rechaza.
- **R4.** Dado un acuse `expired` con `code` nulo, cuando se valida, entonces se acepta; dado un `failed` sin `code` o un estado desconocido, se rechaza.
- **R5.** Dado un documento real de `update/delta` con versión parcial, cuando se valida, entonces se acepta; dado un `node-config` de más de 8 KB o con `publishing.every_s` menor que 30, se rechaza; con 45 s, se acepta.
- **R6.** Dada una orden interactiva con vigencia de 300 s o `attempt = 5`, cuando se valida, entonces se rechaza; dado `update_config` con cuerpo de configuración, se rechaza; con solo `version`, se acepta; dado un documento de *Job* sin `counter`, se rechaza.
- **R7.** Dado el AsyncAPI, cuando se recorre, entonces existen los cinco canales con `$ref` a esquemas existentes.
- **R8.** Dado un documento de *Job* de 32 769 B, cuando se valida, entonces se rechaza.
- **R9.** Dada cualquier operación de `/api/v1`, cuando se inspecciona, entonces declara 400, 403 y 404 `application/problem+json` y, si exige sesión, 401; dada una operación de datos con rol `public` o sin seguridad, el arnés falla.
- **R10.** Dada la API pública, cuando se inspecciona, entonces todas sus operaciones son `GET`, piden la clave y declaran 429.
- **R11.** Dadas las operaciones de flujo y del asistente, cuando se inspeccionan, entonces responden `text/event-stream` con la lista de eventos y `Cache-Control`.
- **R12.** Dada cada herramienta T-01..T-21, cuando se inspecciona, entonces su salida resuelve a un esquema existente.
- **R15.** Dado el OpenAPI, cuando se inspecciona, entonces existen `closeAlert`, los textos de recomendaciones, `listAppLogs`, `getCosts`, la configuración de la IA, los dominios y `createAgentDeployment`.
- **R16.** Dado el OpenAPI, cuando se inspecciona, entonces su sección de *webhooks* declara `application/cloudevents+json` y la cabecera `webhook-signature`.
- **R12 (nulos).** Dada una salida `ToolOut*` con un número no anulable, cuando se ejecuta el arnés, entonces falla (INV-03).
- **R13.** Dado un cambio que quita una propiedad o una operación respecto de la rama principal, cuando se ejecuta el arnés, entonces termina con código ≠ 0.
- **R14.** Dado un ejemplo inválido copiado entre los válidos, cuando se ejecuta el arnés, entonces termina con código ≠ 0.

**Fuera de alcance.** La implementación de la ingesta, del *firmware* y de los controladores (F1–F3); la prueba CP-02 contra el esqueleto del servidor (al crearlo en F0); las reglas de IoT Core y la IaC (SPEC-003); el modelo de datos (SPEC-001).

## 2. Diseño

- **Contratos.**
  - `contracts/schemas/`: `envelope.v1`, `readings.v1`, `occupancy.v1`, `heartbeat.v1`, `event.v1`, `ack.v1`, `command.v1`, `job-document.v1`, `node-config.v2`, `shadow-config.v1`, `shadow-reported.v1` (JSON Schema 2020-12, `$id` `urn:spazia:schema:<kind>:<mayor>`) y el catálogo `command-catalog.v1.json`.
  - `contracts/asyncapi/node-messaging.asyncapi.yaml` (AsyncAPI 3).
  - `contracts/openapi/spazia-api.openapi.yaml` (`/api/v1`, ingreso `/auth/login` y `/auth/callback`, flujo SSE, asistente, esquemas de entrada y salida de T-01..T-21 y *webhook* firmado) y `contracts/openapi/public-api.openapi.yaml` (`/api/public/v1`).
  - `contracts/examples/<kind>/{valid,invalid}/`: 30 válidos y 36 inválidos (CALCULADO), incluidos documentos reales del *Shadow*.
  - `contracts/harness/`: `run.py` (ejemplos, tamaños, órdenes, catálogo y compatibilidad) y `api_checks.py` (OpenAPI, SSE, herramientas y AsyncAPI).
- **Decisiones.**
  - El sobre es plano y abierto (X-02): el prototipo cerraba los esquemas y rechazaba documentos reales del *Shadow*.
  - El nodo nunca declara su identidad en el cuerpo: `node_id` sale del tópico y del certificado; `space_id`, del registro del núcleo (INV-06).
  - `update_config` existe en el catálogo como aviso de mantenimiento; la configuración viaja solo por el *Shadow* (CFL-003).
  - La compatibilidad se compara contra la rama principal; sin base, el arnés lo informa y no falla.
  - Ingreso solo con OIDC de Google (D-09): sin registro, sin contraseña y sin ruta de datos anónima; la API pública con clave de cliente es el único acceso a datos sin sesión de persona (D-23).
  - [SUPUESTO] Rutas que D-09 no fija: cierre de sesión `DELETE /api/v1/auth/sessions/current`, enrolamiento `POST /api/v1/auth/totp-enrollment` y salud `GET /api/v1/health`; cabeceras del *webhook* `webhook-id`, `webhook-timestamp` y `webhook-signature` con ventana de 5 min; campos de textos de recomendaciones, costos y topes de la IA. (paso 2: RFC 9110, para las rutas; cabeceras, paso 1: 03 D-16, firma HMAC-SHA256 e identificador de idempotencia, y paso 2: nombres y ventana de la especificación Standard Webhooks [NO VERIFICADO: fuente sin fila en la bibliografía]; campos de IA, paso 1: 03 D-10, `ai_call` con cuotas y topes)
- **Módulos.** Contrato del que dependen `devices` (órdenes, latidos, eventos y configuración), `telemetry`, `occupancy`, `assistant`, `integration` (API pública) y el nodo; ningún módulo cambia aquí.
- **Datos y migraciones.** Ninguna. Los nombres coinciden con SPEC-001.
- **Eventos.** Los tipos del flujo SSE: `state`, `alert`, `command`, `heartbeat` y `resync`.
- **Seguridad por rol y espacio.** Cada operación declara `x-roles`; la API pública usa el rol `api_client` con alcances y cuota por minuto. El espacio se resuelve en el servidor, nunca desde el cuerpo del nodo.
- **Observabilidad.** `msg_id` es el identificador de correlación de extremo a extremo (RNF-20); `traceparent` lo enlaza con la traza (DLT-020); los errores devuelven `correlation_id`.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Sobre y esquemas de mensajes del nodo | R1–R4 | Inválidos de INV-03 e INV-06 rechazados |
| T2 | `node-config/2`, *Shadow* y *Job* | R5, R8 | Documento real aceptado; límites de tamaño |
| T3 | Catálogo y `command.v1` | R6 | Vigencia por clase, `attempt` y `update_config` sin cuerpo |
| T4 | AsyncAPI 3 | R7 | Cinco canales con `$ref` resueltos |
| T5 | OpenAPI del núcleo, SSE y herramientas | R9, R11, R12 | 400/403/404 en toda operación; T-01..T-21 con salida |
| T6 | OpenAPI pública | R10 | Solo GET, clave y 429 |
| T7 | Arnés y compatibilidad | R13, R14 | Código ≠ 0 con ejemplo roto, propiedad u operación quitada, POST en la API pública o salida numérica no anulable |
| T8 | Ingreso OIDC, rutas de la matriz y *webhook* | R9, R15, R16 | Ninguna ruta de datos sin sesión; rutas y firma presentes |

## 4. Verificación

- **Comandos.** `python -X utf8 contracts/harness/run.py` (opción `--base <ref>` o variable `CONTRACTS_BASE` para la comparación) y `python -X utf8 scripts/ci/validate_contracts.py`.
- **Resultado esperado.** Ambos terminan con código 0 y sin hallazgos. Al redactar: 11 esquemas, 66 ejemplos y 117 operaciones HTTP comprobados (MEDIDO); compatibilidad sin artefactos previos en la rama principal.
- **Filas de evidencia previstas.** EV de CP-01 (arnés contra los ejemplos y, después, contra mensajes del emulador) y EV de CP-02 (errores RFC 9457 del esqueleto del servidor), ambas MEDIDO.
- **Capturas previstas.** Ninguna.

## 5. Antecedente en el prototipo

- **X-02.** Los esquemas cerrados con `additionalProperties: false` rechazaban documentos reales del *Shadow* y campos nuevos del nodo. Se toma la idea de validar en la ingesta y se mejora con esquemas abiertos, prohibiciones explícitas y ejemplos reales.
- **X-12.** El OpenAPI no declaraba 400/403/404. Se mejora con RFC 9457 obligatorio en toda operación, comprobado por el arnés.

## 6. Riesgos

- El modelo de datos (SPEC-001) no lista `threshold_crossed` entre los tipos de `node_event`, mientras que `event.v1` sí lo admite; debe alinearse.
- `reason` por tipo y `publishing.idle_every_s` para la cadencia en reposo quedan en DLT-034 (propuesto); [SUPUESTO] (paso de cada uno: «Método de las decisiones de detalle») fuera de horario los minutos cerrados viajan en un solo `periodic` (lo confirma PV-11); `update_config` de clase mantenimiento; recursos de la API pública (espacios, condiciones actuales, series, ocupación, disponibilidad y eventos).
- La compatibilidad solo protege desde que los contratos estén en la rama principal.

## Método de las decisiones de detalle (AUD-F0-09)

Cada [SUPUESTO] de esta SPEC cita su paso de `procesos/diseno_detalle.md`: paso 1 = el maestro; paso 2 = documentación oficial con «Decisión:»; paso 3 = ADR o DLT; paso 4 = nunca contra una D-##. Solo anota; no cambia el fondo.

- Rutas que D-09 no fija (`DELETE /api/v1/auth/sessions/current`, `POST /api/v1/auth/totp-enrollment`, `GET /api/v1/health`) · paso 2. Decisión: recursos en sustantivo y el verbo HTTP como acción. Motivo: es la práctica de RFC 9110 y de la guía de OpenAPI; no contradicen ninguna D-##. (paso 2: RFC 9110, semántica de métodos HTTP; especificación OpenAPI 3.1)
- Minutos cerrados fuera de horario en un solo `periodic` · pasos 1 y 3. Decisión: un único mensaje periódico. Motivo: reduce el tráfico MQTT y lo confirma PV-11; `reason` por tipo y `publishing.idle_every_s` quedan en DLT-034 (propuesto). (paso 1: 04 PV-11; paso 3: DLT-034, aceptado el 2026-11-25 en la compuerta F0)
- `update_config` de clase mantenimiento · paso 1. Decisión: clase mantenimiento. Motivo: cambia la configuración del nodo, como las demás órdenes de mantenimiento. (paso 1: SD-04 sobre 03 D-07, clases interactiva y de mantenimiento; paso 3: DLT-016)
- Recursos de la API pública · pasos 1 y 2. Decisión: solo lectura con alcances `space:read` y `aggregates:read`. Motivo: mínimo privilegio; RFC 6749 §3.3 define los alcances. (paso 1: 03 D-23, API pública con clave de cliente, y RNF-13; paso 2: OAuth 2.0, RFC 6749 §3.3)

## Adenda 1.6.0 (LOTE-F3-01)

Cambio aditivo del contrato para todo F3 (CP-01: ninguna operación, esquema, propiedad ni valor de enumeración se retira; ningún campo nuevo obligatorio en esquemas previos). AsyncAPI y JSON Schema no cambian: `display_message` ya existe en `command.v1` (texto 1–140, severidad, `ttl_s` 5–3600). 134 → 164 `operationId` (163 bajo `paths` más 1 *webhook*).

- R1. Cuando una ruta de F3 opere sobre un espacio, el contrato debe ubicarla bajo `/api/v1/spaces/{space_id}/…`; las escrituras globales son solo de `admin` (DLT-036).
- R2. `notification` (LOTE-F3-04): `markAllNotificationsRead`, `getNotificationSettings`, `updateNotificationSettings`, `listMyNotificationConsents`, `getEmailBudget`; `Notification` suma `source_id`, `stage` y los orígenes `closure`, `report`, `bulletin`; `listMyNotifications` suma `unread`; `RecipientRule` suma `target_user_id` y `quiet_enabled`.
- R3. `reporting` (LOTE-F3-03): `listIndicatorDefinitions`, `compareIndicators`, `getSpacePattern`, `getSpaceDataQuality`, `getNodeDataQuality`, `getReservationStats`, `listReservationUsage`, `getWeeklyReservationUsage`, `listIndicatorGoals`, `setIndicatorGoal`, `deleteIndicatorGoal`, `exportSpaceData`; `ReportCreate` suma `daily`, `xlsx` y `sections`; `listIndicators` admite `user` (subconjunto de audiencia user).
- R4. `scheduling` (LOTE-F3-02): `ScheduledTask` suma `run_at`, `title`, los tipos `partition_maintenance` y `daily_ops_report`; `cron_expr` deja de ser obligatorio y admite null (exactamente uno de ambos); `TaskRun` suma `retry_at`.
- R5. `devices` (LOTE-F3-05): `listNodeOnboardings`, `startNodeOnboarding`, `getNodeOnboarding`, `listDisplayMessages`, `createDisplayMessage`, `cancelDisplayMessage`, `resendSpaceNodeCommand`, `resendNodeCommand`; `CommandCreate.type` suma `capture_config_image`.
- R6. `operations` y `audit` (LOTE-F3-06/07): `getBackupStatus`, `listBackupDrills`, `recordBackupDrill`, `updateBackupDrill`, `getPlatformHealth`; `listAuditLogs` suma `actor_id` y `action`; `listAppLogs`, `correlation_id` y `msg_id`.
- R7. Toda cifra que puede faltar se declara `number|null` (INV-03); las fracciones calculadas siempre (completitud, cobertura) llevan `x-never-missing`.

Verificación: `python -X utf8 scripts/ci/validate_contracts.py`, CP-01 (`node --experimental-strip-types --test tools/acceptance/contracts/*.spec.ts`) y `SkeletonProblemTest` (164 operaciones, todas rechazan sin sesión salvo las tres anónimas).
