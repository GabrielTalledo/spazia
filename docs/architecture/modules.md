# Mapa de módulos del núcleo

Monolito modular con Spring Modulith (03 D-02, D-03), paquete raíz `pe.edu.pucp.tesis.spazia`, 16 módulos (06 §3). Cada módulo expone su API pública en el paquete raíz del módulo (interfaces y registros inmutables) y en el subpaquete `events`; todo lo demás es interno (`internal`). Las fronteras se comprueban en la CI con `ApplicationModules.verify()` (CP-03, RNF-22). Fuente de diseño: SPEC-003; tablas y migraciones: [data-model.md](data-model.md) §8.

## 1. Reglas de dependencia

- **Sin ciclos.** El grafo de §3 es acíclico; un módulo solo usa la API pública de los módulos que declara en `@ApplicationModule(allowedDependencies = …)`.
- **`shared` no depende de ningún módulo de dominio.** Ofrece infraestructura transversal e interfaces que otros implementan (inversión de dependencias).
- **Autorización por espacio en el servidor (INV-05).** `shared` define `SpaceAccessPolicy` y `CurrentActor`; `identity` los implementa leyendo rol y `space_assignment` en cada petición. Así ningún módulo depende de `identity` solo para autorizar.
- **Eventos después de confirmar.** Los eventos entre módulos se publican dentro de la transacción y se entregan al confirmar, con el registro de publicaciones del marco para reintentar (INV-10). Las rutas que exigen pérdida cero (ingreso del nodo) usan llamadas síncronas dentro de la misma transacción, no eventos.
- **Puertos externos.** Todo servicio de terceros se usa a través de una interfaz del módulo dueño; los adaptadores son internos y se eligen por configuración (03 D-01, D-10).
- **Datos.** Cada tabla tiene un único módulo dueño que la escribe; otro módulo la lee solo por la API pública del dueño. Las llaves foráneas entre módulos existen en la base (data-model §8), pero no autorizan consultas cruzadas en el código.

## 2. Módulos

| # | Módulo | Responsabilidad | API pública (servicios y prefijo de rutas) | Publica | Consume | Tablas | Puertos externos |
|---|---|---|---|---|---|---|---|
| 1 | `shared` | Núcleo transversal: errores RFC 9457, correlación y `traceparent`, reloj, cabeceras seguras, verificación de `Origin` y anti-CSRF, límites de tasa, registro de aplicación, flujo en vivo SSE y su puente LISTEN/NOTIFY | `SpaceAccessPolicy`, `CurrentActor`, `RateLimiter`, `ProblemFactory`, `Clock`, `LiveStreams` (abrir, emitir, cerrar por usuario o por espacio), `AppLogRetention`; rutas `/api/v1/stream` (SSE), `/api/v1/health` (ruta [SUPUESTO]: los maestros piden una comprobación de salud sin fijar la ruta) | — | — | `rate_bucket`, `app_log` | `ParameterStore` (lectura de parámetros y secretos), `ObjectStorage` (fotos, volcados, artefactos; URL prefirmadas) |
| 2 | `space` | Espacios, zonas, polígonos, catálogo de variables por espacio y fotos | `SpaceDirectory` (consultar espacio, zonas, variables habilitadas, capacidad); `/api/v1/spaces`, `/api/v1/spaces/{space_id}` y sus `variables`, `zones`, `photos` y `boundary` (`PUT`, DLT-035) | `SpaceCreated`, `SpaceUpdated`, `SpaceArchived` | — | `space`, `zone`, `variable_catalog`, `space_variable`, `space_photo` | — |
| 3 | `identity` | Ingreso OIDC, sesiones, TOTP, usuarios, roles, asignación a espacios, listas de dominios y correos permitidos, administrador semilla | `AccessControl` (implementa `SpaceAccessPolicy`), `UserDirectory` (destinatarios por rol y espacio, preferencias de contacto); `/auth/login` y `/auth/callback` en la raíz (D-09), `/api/v1/auth/sessions/**` (TOTP y cierre), `/api/v1/me/**`, `/api/v1/users/**` (incluye `space-assignments`); listas de dominios y correos en F2 (ruta pendiente del contrato) | `UserRoleChanged`, `SpaceAssignmentChanged`, `UserDeactivated` | `SpaceArchived` | `app_user`, `space_assignment`, `user_session`, `totp_factor` | `IdentityProvider` (Google OIDC; lista de proveedores configurable) |
| 4 | `audit` | Registro de auditoría solo inserción y su consulta | `AuditTrail.record(acción, actor, objeto, resultado)` en la transacción del llamador; `/api/v1/audit-logs` (solo `admin`) | — | — | `audit_log` | — |
| 5 | `devices` | Nodos, *Things*, asignación a espacios, órdenes, *Shadow*, despliegues de agente y modelo con reversión, cuarentena, certificados, vista instantánea efímera, ingreso de mensajes del nodo; desde F5, baja, rotación de certificados por CSR, despliegue del agente por etapas, salud de la flota y modos | `NodeDirectory` (nodo → espacio vigente), `CommandService`, `DeploymentService`, SPI `NodeMessageHandler` (telemetría y ocupación la implementan); en `devices :: api` (F5), `FleetHealth`, `NodeModes`, `MaintenanceCommands` y `DisplayMessages` (mensaje de pantalla que confirma una acción del asistente, LOTE-F5-05); `/api/v1/nodes/**` (incluye `config`, `commands`, `snapshots`; las escrituras globales son solo `admin`), `/api/v1/spaces/{space_id}/nodes/{node_id}/{location,config,commands,snapshots}` y `/api/v1/spaces/{space_id}/model-deployments` (rutas espejo de `operator`, DLT-035 y DLT-036), `/api/v1/model-versions`, `/api/v1/model-deployments` (`POST` solo `admin`) | `NodeStatusChanged`, `NodeQuarantined`, `CommandCompleted`, `DeploymentRolledBack`, `CertificateExpiring`, `NodeDecommissioned`, `CertificateRotated`, `CertificateRotationFailed`, `AgentDeploymentAborted`, `NodeModeChanged`, `NodeQuarantineChanged` (F5-04) | — | `model_version`, `node`, `node_assignment`, `model_deployment`, `command`, `node_event`, `node_heartbeat` | `DeviceGateway` (adaptador IoT Core: *Shadow*, órdenes, *Jobs*, certificados, cliente efímero MQTT sobre WebSocket SigV4 de D-27); `NodeMessageSource` (adaptador SQS con sondeo largo y cola de mensajes fallidos) |
| 6 | `telemetry` | Lecturas por minuto, agregados por hora y día, estado vigente por espacio y variable | `TelemetryQuery` (series, estado vigente); implementa `NodeMessageHandler` para `readings`; `/api/v1/spaces/{space_id}/current`, `/api/v1/spaces/{space_id}/series` | `SpaceStateChanged` | — | `reading_minute`, `reading_hour`, `reading_day`, `space_state` | — |
| 7 | `occupancy` | Conteos, agregados y nivel de ocupación con bandera de calidad | `OccupancyQuery`; implementa `NodeMessageHandler` para `occupancy`; `/api/v1/spaces/{space_id}/occupancy/series`; F5: `/api/v1/validation/model-comparison` (comparación de versiones del modelo, LOTE-F5-05) | `OccupancyLevelChanged` | — | `occupancy_count`, `occupancy_hour`, `occupancy_day` | — |
| 8 | `booking` | Política de reservas, calendario, reservas, cierres y eventos | `BookingQuery`, `ClosureService`; F5 (LOTE-F5-05): `ReservationCommands` y `ClosureCommands`, puertos de escritura con validación previa que usan los ejecutores de acciones del asistente; `/api/v1/spaces/{space_id}/booking-policy`, `/availability`, `/reservations/**`, `/closures/**`, `/events/**` (incluye `registrations` y `attendance`), `/waitlist/**`, `/reservation-series/**`, `/calendar`, `/events.ics`; `/api/v1/me/reservations`, `/me/reservations.ics`, `/me/event-registrations`, `/me/waitlist`, `/me/reservation-series` (F5, SPEC-025); manejadores de `scheduling` `waitlist_offers`, `no_show_release` y `reservation_series` | `ReservationConfirmed`, `ReservationCancelled`, `ClosureDeclared`; F5: `WaitlistOfferIssued`, `ReservationReleased`, `ReservationSeriesOccurrenceConflicted`, `EventRegistrationChanged` | `SpaceArchived` | `booking_policy`, `calendar_slot`, `reservation`, `closure`, `event`; F5: `event_registration`, `reservation_series`, `reservation_series_occurrence`, `waitlist_entry` | — |
| 9 | `alerting` | Reglas, evaluación, alertas con estado, escalada y reglas de destinatarios | `AlertQuery`; `/api/v1/spaces/{space_id}/alerts/**`, `/alert-rules/**`, `/recipient-rules/**` | `AlertRaised`, `AlertEscalated`, `AlertAcknowledged`, `AlertResolved` | `SpaceStateChanged`, `OccupancyLevelChanged`, `NodeStatusChanged`, `NodeQuarantined`, `CertificateExpiring`, `DeploymentRolledBack` | `alert_rule`, `alert`, `recipient_rule` | — |
| 10 | `notification` | Entrega por canal con reintentos, bandeja, avisos públicos | `NotificationService`, `NoticeService`; implementa `assistant.api.NoticeDrafts` (borradores) y `assistant.api.ProposedActionHandler` (aviso confirmado, LOTE-F5-05); `/api/v1/me/notifications/**`, `/api/v1/spaces/{space_id}/notices/**` | `NoticePublished` | `AlertRaised`, `AlertEscalated`, `ClosureDeclared`, `ReservationConfirmed`, `ReservationCancelled`, `ReportReady`, `WorkItemAssigned`, `WorkItemOverdue`, `IncidentReported`; F5: `WaitlistOfferIssued`, `ReservationReleased`, `ReservationSeriesOccurrenceConflicted`, `EventRegistrationChanged` (DPR-091) | `notification`, `notice` | `NotificationChannel` (correo transaccional, plataforma, Telegram) |
| 11 | `scheduling` | Planificador propio con `FOR UPDATE SKIP LOCKED`, una ejecución por ventana, reintentos | SPI `ScheduledTaskHandler` (cada módulo registra sus tipos de tarea); `/api/v1/scheduled-tasks/**` (incluye `runs`; escrituras globales solo `admin`) y `/api/v1/spaces/{space_id}/scheduled-tasks/**` (rutas espejo de `operator`, DLT-036) | `TaskRunFailed` | — | `scheduled_task`, `task_run` | — |
| 12 | `reporting` | Reportes diarios y semanales, indicadores diarios, exportaciones | `ReportQuery`, `IndicatorQuery`; en `reporting :: api` (F5), `OpenData` y `Anomalies`; implementa `ScheduledTaskHandler` (reporte, boletín, recálculo de indicadores, `anomaly_scan`); `/api/v1/spaces/{space_id}/reports/**`, `/api/v1/spaces/{space_id}/indicators`; F5 (LOTE-F5-05): `/api/v1/spaces/{space_id}/anomalies`, `/forecast` y `/uvi-comparison` | `ReportReady` | — | `report`, `indicator_day`; F5: `anomaly`, `official_uvi_forecast` | — |
| 13 | `operations` | Tablero de tareas de operación ligado a alertas, nodos y espacios | `operations.api.WorkItems`; implementa `assistant.api.ProposedActionHandler` (tarea confirmada, LOTE-F5-05); `/api/v1/work-items`, `/api/v1/me/incidents` y, bajo `/api/v1/spaces/{space_id}`, `/work-items/**`, `/incidents/**` y `/alerts/{alert_id}/work-items` | `WorkItemAssigned`, `WorkItemOverdue`, `IncidentReported` | — | `work_item`, `work_item_comment`, `work_item_event`, `work_item_check`, `incident` | — |
| 14 | `integration` | API pública de solo lectura agregada, claves de cliente, *webhooks* con bandeja de salida | `/api/public/v1/**`, `/api/v1/api-clients/**`, `/api/v1/spaces/{space_id}/webhooks/**` | `WebhookDisabled` (tipo en `shared`) | `AlertRaised`, `AlertResolved`, `OccupancyLevelChanged`, `ClosureDeclared`, `NoticePublished` | `webhook`, `webhook_delivery`, `api_client` | `WebhookTransport` (HTTP saliente con firma HMAC-SHA256 y defensa SSRF) |
| 15 | `assistant` | Conversaciones, herramientas T-01 a T-24, acciones propuestas con confirmación de la persona, borradores de aviso, verificador de cifras, cuotas y topes en USD | En `assistant :: api` (F5), los puertos invertidos `ProposedActionHandler` (lo implementan los módulos dueños del efecto) y `NoticeDrafts` (lo implementa `notification`); `/api/v1/assistant/**` (mensaje por POST, respuesta por SSE), `/api/v1/assistant/proposed-actions/**` (listar, consultar, `confirm`, `reject`) y `/api/v1/spaces/{space_id}/assistant/drafts` (LOTE-F5-05) | — | — | `ai_call`, `ai_conversation`, `ai_message`; F5: `ai_proposed_action` | `LanguageModelPort` (adaptador de API directa; rutas alternas configurables; modo sin IA, INV-09) |
| 16 | `recommendation` | Recomendaciones de horario y condiciones calculadas a partir de estado, ocupación y calendario | `RecommendationQuery`; `/api/v1/spaces/{space_id}/recommendations` | — | — | sin tablas en F0 | — |

Los prefijos de rutas son orientativos; el catálogo exacto lo fija el contrato OpenAPI (SD-03).

## 3. Dependencias permitidas

```mermaid
flowchart BT
  shared
  space --> shared
  audit --> shared
  identity --> space & audit
  devices --> space & audit & scheduling
  telemetry --> space & devices
  occupancy --> space & devices
  booking --> space & audit & scheduling & occupancy
  alerting --> space & audit & telemetry & occupancy & devices
  scheduling --> space & audit
  reporting --> space & telemetry & occupancy & booking & alerting & devices & scheduling
  notification --> space & audit & identity & alerting & booking & reporting & operations & scheduling & assistant & devices & occupancy
  operations --> space & audit & identity & alerting & devices & scheduling & assistant
  integration --> space & audit & identity & telemetry & occupancy & booking & alerting & reporting & scheduling & devices
  recommendation --> space & telemetry & occupancy & booking
  assistant --> space & audit & telemetry & occupancy & booking & alerting & reporting & devices & recommendation & identity & scheduling
```

El diagrama se genera de la tabla: cada flecha es una dependencia permitida y todas implican también `shared`, que se omite por claridad (salvo en `space` y `audit`, que solo dependen de él). La dependencia es transitiva solo para leer tipos: cada módulo declara explícitamente todo módulo cuya API usa.

| Módulo | `allowedDependencies` |
|---|---|
| `shared` | ninguna |
| `space` | `shared` |
| `audit` | `shared` |
| `identity` | `shared`, `space`, `audit` |
| `devices` | `shared`, `space`, `audit`, `scheduling` |
| `telemetry` | `shared`, `space`, `devices` |
| `occupancy` | `shared`, `space`, `devices` |
| `booking` | `shared`, `space`, `audit`, `scheduling`, `occupancy` |
| `alerting` | `shared`, `space`, `audit`, `telemetry`, `occupancy`, `devices` |
| `scheduling` | `shared`, `space`, `audit` |
| `reporting` | `shared`, `space`, `telemetry`, `occupancy`, `booking`, `alerting`, `devices`, `scheduling` |
| `notification` | `shared`, `space`, `audit`, `identity`, `alerting`, `booking`, `reporting`, `operations`, `scheduling`, `assistant`, `devices`, `occupancy` |
| `operations` | `shared`, `space`, `audit`, `identity`, `alerting`, `devices`, `scheduling`, `assistant` |
| `integration` | `shared`, `space`, `audit`, `telemetry`, `occupancy`, `booking`, `alerting`, `reporting`, `scheduling`, `devices`, `identity` |
| `recommendation` | `shared`, `space`, `telemetry`, `occupancy`, `booking` |
| `assistant` | `shared`, `space`, `audit`, `telemetry`, `occupancy`, `booking`, `alerting`, `reporting`, `devices`, `recommendation`, `identity`, `scheduling` |

`booking` suma en F5 (LOTE-F5-01, SPEC-025 §2.2, DPR-079) `scheduling`, para registrar las tareas de lista de espera, inasistencia y series, y `occupancy` junto con su interfaz con nombre `occupancy :: query`, para el registro de asistencia. La declaración permite los tipos publicados en el paquete base de `occupancy` y los de `query`; por diseño, `booking` usa solo `occupancy :: query`, y la compilación no impide por sí sola usar los del paquete base. LOTE-F5-02 lo cumple: lee las capturas por minuto con `OccupancyQuery.spaceCountsPerMinute` (DPR-088 a) y registra sus tres manejadores en `scheduling`; ninguna clase de `booking` usa tipos del paquete base de `occupancy` ni consulta sus tablas. No crea ciclos: ni `occupancy` ni `scheduling` dependen de `booking`.

La tabla y el diagrama nombran módulos; el calificador `:: <interfaz>` de `allowedDependencies` (como `shared :: web` o `occupancy :: query`) acota qué subpaquete publicado se puede usar. LOTE-F5-01 publica además la interfaz con nombre `api` en `space`, `devices`, `booking`, `reporting`, `notification`, `operations` y `assistant` para los puertos de F5 (SPEC-025 a SPEC-030). Quien use un puerto de otro módulo, o lo implemente (como los puertos invertidos de `assistant`, DPR-076), declara `<módulo> :: api` en su `package-info.java`. Declaraciones vigentes:

| Módulo | Declara | Para qué | Lote |
|---|---|---|---|
| `integration` | `reporting :: api` | Servir los datos abiertos por el puerto `OpenData` (FE-90, DPR-089) | LOTE-F5-03 |
| `assistant` | `reporting :: api` | Leer las anomalías por `Anomalies` en la herramienta T-17 | LOTE-F5-05 |
| `assistant` | `devices :: api` | Emitir el mensaje de pantalla confirmado por `DisplayMessages` | LOTE-F5-05 |
| `notification` | `assistant :: api` | Implementar `NoticeDrafts` y el ejecutor de avisos (`ProposedActionHandler`) | LOTE-F5-05 |
| `operations` | `assistant :: api` | Implementar el ejecutor de tareas (`ProposedActionHandler`) | LOTE-F5-05 |

Ninguna crea ciclos: `reporting` y `devices` no dependen de `integration` ni de `assistant`, y `assistant` no depende de `notification` ni de `operations` (los efectos le llegan por los puertos que esos módulos implementan). Los puertos `ReservationCommands` y `ClosureCommands` están en el paquete base de `booking`, que `assistant` ya declaraba.

`integration` lee los agregados que expone y consume los hechos que reenvía de sus módulos dueños (SPEC-022 §2), y usa `identity` solo por `FeatureSwitches` para apagar sus funciones; no depende de `notification` ni nadie depende de él, así que su aviso de webhook deshabilitado es un evento de `shared`.

`devices`, `telemetry`, `occupancy`, `notification`, `reporting` y `operations` registran además sus tipos de tarea en `scheduling` mediante el SPI `ScheduledTaskHandler`, lo que agrega `scheduling` a sus dependencias permitidas cuando se implementen (F3; `devices` y `operations` la declaran desde LOTE-F3-01). El reparto de tipos está en el javadoc de `TaskType`. Ninguna de esas aristas crea ciclos porque `scheduling` solo depende de `shared`, `space` y `audit`.

## 4. Ingreso del nodo

`devices` es la frontera con el borde. `NodeMessageSource` lee la cola de ingreso, valida el sobre contra el esquema del contrato y que el *Thing* del tópico coincida con el `node_id` del mensaje (INV-06), registra `node_event` con `UNIQUE (node_id, msg_id)` (INV-02) y entrega el cuerpo al `NodeMessageHandler` del tipo (`readings` → `telemetry`, `occupancy` → `occupancy`; `heartbeat`, `event` y `ack` quedan en `devices`) en la misma transacción. El consumidor usa espera larga de 20 s, lotes de 10 mensajes, visibilidad de 60 s y `maxReceiveCount` de 5 (03 D-05). El mensaje se borra de la cola solo después de confirmar. El consumidor distingue dos fallos: si falla una dependencia (la base no responde), abre un interruptor de circuito y suspende el sondeo, de modo que no consume recepciones y ningún mensaje pasa a la cola de fallidos por esa causa (PV-05: base caída 30 min, 0 perdidos y 0 en fallidos); si falla el procesamiento del mensaje, se reintenta hasta 5 veces y luego pasa a fallidos, que retiene 14 días y alarma con un mensaje. Un mensaje que no supera la validación del esquema no se reintenta: se registra como rechazado con su motivo y se borra. El reingreso desde fallidos es una tarea de operación documentada (RNF-08: 0 mensajes perdidos con el núcleo o la base caídos hasta 24 h).

### 4.1 Zonas y validación del conteo (ADR-0024, LOTE-F4-07)

- **Zonas hacia el nodo.** `space` publica una versión del conjunto de zonas y emite `ZoneSetPublished(spaceId, version, nodeId?)`; `devices` lo consume, escribe el *Shadow* `zones` (`zone-set/1`) y luego `config.vision.zones_version`. El 409 de `createZoneVersion` («nodo sin conteo») usa el puerto `space.ZoneTargets`, que define `space` e implementa `devices` (inversión de dependencia): la única arista sigue siendo `devices → space`.
- **Validación por la ingesta.** El tipo `validation` entra por la misma cola que el resto de mensajes del nodo (INV-01, INV-02, INV-06). `devices` comprueba que `command_id` sea un `run_validation_capture` de ese nodo y publica `ValidationResultReceived` en la misma transacción; `occupancy` lo consume y acumula en `validation_session_part`.
- **Esquema del agente.** `devices` guarda el esquema de parámetros en `agent_release` y lo resuelve por la referencia que el nodo reporta en el *Shadow* `config` (409 `agent_params_schema_unavailable` si no se resuelve).

## 5. Flujo en vivo y revocación

`shared.LiveStreams` (API pública: `closeUser`, `closeSpace`) mantiene los flujos SSE abiertos por usuario y espacio y los alimenta desde `NOTIFY` en el canal `spazia_live` con carga `{space_id, kind, version}` que emite `telemetry` tras el *commit* (03 D-02 L250, D-08). Un oyente JDBC dedicado por réplica, fuera del *pool*, recibe los avisos; un latido `NOTIFY` cada 15 s lo mantiene vivo y, si pasan 45 s sin ningún aviso, reconecta y los clientes reciben `resync`. El primer cambio de un espacio sale de inmediato y los siguientes, en ventanas de 1 s por espacio (SD-03); el evento `state` lleva las condiciones vigentes leídas tras la ventana mediante `shared.LiveStateSource`, que implementa `telemetry`. Cada cliente recibe solo los espacios que `SpaceAccessPolicy` le permite (INV-05). `identity` llama a `LiveStreams.closeUser` al cerrar o revocar una sesión y a `LiveStreams.closeSpace` al retirar un espacio a un operador, sin esperar al vencimiento de la sesión; el cierre ocurre en menos de 5 s (PV-07 (i), DLT-028).

## 6. Pendiente

- El catálogo de rutas y esquemas de eventos se cierra con el contrato OpenAPI y AsyncAPI (SPEC-002).
- Las dependencias de `scheduling` de §3 se activan en F3.
- La vista de componentes de 03 §6 dibuja la cola de ingreso hacia `telemetry` y agrupa menos módulos; este mapa sigue los 16 módulos de 06 §3 y pone la lectura de la cola en `devices` (§4), mientras `telemetry` conserva la ingesta de lecturas. Queda propuesto como suplemento (SPEC-003 §6).
- Las tablas de §2 coinciden una a una con los dueños de data-model §8 (47 tablas). Las tablas que agregan las fases (data-model §9) se suman al módulo indicado allí al llegar su fase; además `identity` recibe `allowed_email` en F2 (SD-11, [SUPUESTO]) y las encuestas de FE-38 van a `notification` según 06 §3, no a `operations` (SPEC-003 §2.3).
