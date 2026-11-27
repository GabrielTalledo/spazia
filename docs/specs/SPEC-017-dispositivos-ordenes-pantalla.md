# SPEC-017 · Alta guiada, órdenes desde la consola y pantalla del nodo

| Campo | Valor |
|---|---|
| **Fase** | F3 |
| **Estado** | implementada (núcleo; nodo y web en el mismo lote) |
| **FE** | FE-52, FE-56, FE-61, FE-100, FE-117 |
| **RF** | RF-05 |
| **RNF** | RNF-10 (el nodo publica ≤ 15 min tras el alta), RNF-12 (mínimo privilegio de IoT) |
| **D** | D-07, D-16, D-20 |
| **INV** | INV-08 |
| **PV/CP** | CP-16; PV-04 (orden emitida durante el corte, LOTE-F3-08) |
| **SD** | SD-04, SD-09 |
| **Deltas activos** | DLT-016 (vigencia y `ttl_s`), DLT-019 (auditoría inalterable), DLT-036, DLT-037 |
| **Fuentes leídas íntegras** | 02 §5.4 (FE-100), §5.8 (FE-52, FE-56, FE-61, FE-117); 03 INV-08, D-07 (L904–L920), F-06, tabla de riesgos (L2120–L2128); SD-04; DLT-016; ADR-0014; OpenAPI 1.6.0 (`node-onboardings`, `display-messages`, `resend`); `command.v1`, `node-config.v2` |

Marcas: [SUPUESTO], «Pregunta abierta:», [NECESITA ACLARACIÓN]. Cifras con MEDIDO, CALCULADO o ESTIMADO.

## 1. Requisitos

**Historias.** Como `admin`, quiero dar de alta un nodo con una guía y verlo publicar. Como `operator` o `admin`, quiero enviar órdenes y mensajes a la pantalla del nodo de mi espacio, reenviarlos sin duplicar su efecto y ver quién hizo qué.

- **R1 (FE-56, INV-08, SD-04).** Cuando se emite una orden, el sistema debe fijar su vigencia por clase (60 s interactiva, 300 s mantenimiento) y pasarla a `expired` al vencer.
- **R2 (DLT-016).** Cuando se pide un reenvío, el sistema debe publicar la misma orden con el mismo `command_id` y `attempt + 1`, hasta 3 reenvíos; tras 3, o con la orden vencida o ya recibida, debe responder 409.
- **R3 (FE-61, DLT-019).** Cuando se emite o reenvía una orden, se crea o cancela un mensaje, o se inicia un alta, el sistema debe escribir una fila en `audit_log`; la API no expone edición ni borrado y la base rechaza `UPDATE` y `DELETE`.
- **R4 (FE-117).** Cuando se crea un mensaje de pantalla, el sistema debe emitir `display_message` con `ttl_s` = lo que falta hasta `ends_at` (≤ 3600 s; si no, 422) o, si empieza en el futuro, emitirlo el barrido al llegar `starts_at`; al cancelarlo activo, debe emitir `clear_display`.
- **R5 (FE-117, SD-09).** Cuando el planificador ejecuta una tarea `command`, el manejador de `devices` debe emitir la orden (o crear el mensaje programado) una sola vez por `task_run_id`.
- **R6 (FE-52, RNF-10).** Cuando el `admin` inicia un alta, el sistema debe recorrer `register → certificate → policy → assignment → first_publish` sin saltos, devolver el certificado solo en esa respuesta, cerrar el alta (`done`, nodo `active`) con la primera publicación y dejarla `failed` (`first_publish_timeout`) a los 15 min sin ella.
- **R7 (defecto QA F2).** Cuando se consulta la configuración de un nodo sin configuración deseada, el sistema debe responder la de fábrica (versión 1), no 404.
- **R8 (FE-100, F-02, DLT-019).** Cuando se pide la alarma local de una alerta, el sistema debe emitir a cada nodo del espacio `display_message` y, si la regla lo pide, `play_sound` (origen `system`, `origin_id` = `alert_id`, auditadas); al cerrarse, `clear_display` a esos nodos; una repetición del mismo episodio no emite otra orden.
- **R9 (FE-100, OpenAPI 1.7.0).** Cuando se abre una alerta cuya regla tiene `local_alarm` distinto de `none`, el sistema debe pedir la alarma local (sonido solo con `display_sound`) y, al cerrarse, `clear_display`; con `none` no emite órdenes.

**Criterios.** R1, R2 y R3: `DeviceOrdersApiTest.resendKeepsCommandIdThenConflictsAndAuditIsAppendOnly`. R4: `displayMessageCreateAndCancel`. R6 y R7: `onboardingCompletesOnFirstPublishAndConfigHasDefault`. R8: `LocalAlarmsTest.openThenCloseIsIdempotentPerEpisode`. R9: `LocalAlarmListenerTest`. CP-16 de punta a punta: escenario protegido del `qa`.

**Fuera de alcance.** CP-17 en banco (F5); PV-04 (LOTE-F3-08).

## 2. Diseño

- **Contratos.** OpenAPI 1.7.0: campo opcional `local_alarm` en `AlertRule` (DPR-019); ejemplo nuevo `contracts/examples/command/valid/play-sound-alert-fe100.json`.
- **Módulo `devices`.** `CommandResendController` (rutas espejo y global), `DisplayMessageController`/`Service`/`Store`, `OnboardingController`/`Service`, puerto `NodeProvisioner` (`InMemoryNodeProvisioner` en local; `CloudNodeProvisioner` invoca al aprovisionador Lambda con IAM propia y falla cerrado en la nube), `CommandTaskHandler` (SPI `ScheduledTaskHandler`, tipo `COMMAND`), API pública `LocalAlarms` (`LocalAlarmService`). Dependencias: `shared`, `space`, `audit`, `scheduling`.
- **Datos.** `display_message` y `node_onboarding` (migraciones del LOTE-F3-01); `command.origin_kind` admite `user`, `task` y `system` (`V202611261410__command_system_origin.sql`, con `uq_command_system_origin` parcial para la idempotencia por episodio).
- **Barridos** (`DeviceSweeps`): mensajes cada 5 s (`FOR UPDATE SKIP LOCKED`: dos réplicas no emiten dos veces), altas cada 60 s.
- **Seguridad.** Órdenes, reenvíos y mensajes: `operator` en sus espacios (ajeno 403; nodo de otro espacio 404) y `admin`; alta solo `admin`. El rol del núcleo no crea ni vincula en IoT (`IotLeastPrivilegeTest`).

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Reenvío con tope y auditoría | R1–R3 | `DeviceOrdersApiTest` |
| T2 | Mensajes y manejador del planificador | R4, R5 | `DeviceOrdersApiTest` |
| T3 | Alta por pasos y configuración de fábrica | R6, R7 | `DeviceOrdersApiTest` |
| T4 | Alarma local por regla desde la nube | R8 | `LocalAlarmsTest` |
| T5 | Campo de la regla y oyente en `alerting` | R9 | `LocalAlarmListenerTest` |

## 4. Pendientes

- **Aprovisionador de la nube [NECESITA ACLARACIÓN].** RNF-12 y la tabla de riesgos de 03 prohíben al rol del núcleo crear y vincular; el alta en la nube exige un aprovisionador con IAM propia acotada (`iot:CreateThing`, `CreateCertificateFromCsr`, `AttachThingPrincipal` y `AttachPolicy` solo sobre `policy/tesis-spazia-<entorno>-node`), invocado por el núcleo (función en `functions/` y su rol en `infra/`). Hasta entonces el alta en la nube queda `failed` en `certificate` (`certificate_failed`).
- **FE-100 (resuelto, DPR-019).** El oyente vive en `alerting` (`LocalAlarmListener`): en `devices` crearía el ciclo `alerting ↔ devices`. La regla lleva `local_alarm` (OpenAPI 1.7.0).
