# Módulo `notification`

**Estado.** Núcleo de F3 (SPEC-016), comunicaciones de F4 (LOTE-F4-04, SPEC-021), aviso de *webhook* deshabilitado (LOTE-F4-05) y avisos del conteo y de la copia lógica (LOTE-F4-07). Comunicación de F5 (LOTE-F5-03, SPEC-026): aprobación de envíos masivos, boletín programado, encuestas anónimas y canal Telegram (§10). Avisos de incidencias y tareas (LOTE-F5-06, §11).

## 1. Responsabilidad
Destinatarios, canales, bandeja, consentimiento y presupuesto diario de correo; el correo entra por el puerto `NotificationChannel` con un adaptador por proveedor (D-17, ADR-0016). Fuente: 06 §3. Qué no hace: no decide cuándo escala una alerta (lo hace `alerting`) ni edita reservas (`booking`).

## 2. API
- Pública: `NotificationChannel` (puerto de canal externo).
- REST: `GET /api/v1/me/notifications`, `POST /api/v1/me/notifications/{notification_id}/read`, `POST /api/v1/me/notifications/read-all`, `GET|PUT /api/v1/me/notification-settings`, `GET /api/v1/me/notification-consents`, `GET /api/v1/email-budget` (`admin`).
- Dependencias permitidas: `shared` (y `shared :: web`), `space`, `audit`, `identity`, `alerting`, `booking`, `reporting`, `operations`, `scheduling`, `assistant`, `devices`, `occupancy`.
- Desde LOTE-F5-05 declara también `assistant :: api`, para implementar `NoticeDrafts` (`AssistantNoticeDrafts`) y el ejecutor de avisos confirmados `ProposedActionHandler` (`NoticeActionHandler`).

## 3. Tablas
`notification` (cola de salida y bandeja), `notification_email_budget`, `channel_preference`, `notification_consent`, `notice`. Desde F5 suma las tablas de aprobación, boletín, encuestas y Telegram (§10). Lecturas de solo consulta de `recipient_rule`, `app_user` y `space_assignment` en `RecipientQueries` (deuda en SPEC-016 §5). Las reservas se leen por el puerto `booking.ReservationLookup` (audiencias, titulares de un cierre y la reserva que relee el recordatorio) y los favoritos por `identity.FavoriteSpaces`; `notification` no lee tablas de `booking`.

## 4. Eventos
Consume `AlertChanged` (`opened`, `escalated`), `ClosureScheduled` (`notify_affected`) y los eventos de F4 (§8 y §9); desde F5, `AlertChanged` también alimenta el canal Telegram. Consume además `IncidentReported`, `WorkItemAssigned` y `WorkItemOverdue` de `operations` (§11). No publica eventos para otros módulos; dentro del módulo usa `SendApprovalRequested`, `SendApprovalDecided` y `SurveyPublished` (§10).

## 5. Invariantes
INV-10: el aviso en la plataforma se inserta antes de cualquier canal externo y el correo sale después por `EmailDispatcher`. Un aviso por persona, canal y episodio (`uq_notification_dedup`, `uq_notification_alert_recipient_channel`). Tope diario atómico.

## 6. Pruebas
`NotificationDeliveryTest` (INV-10, CP-37, CP-11, silencio, FE-32), `InboxApiTest` (FE-36, FE-30), `ResendEmailChannelTest` (doble HTTP), `ModuleBoundariesTest` (CP-03).

## 7. Configuración
`spazia.notification.email.provider` (`none` = doble en memoria, `resend`), `from`, `api-key-parameter` (nombre en SSM, nunca la clave), `daily-budget` (80), `retry-window-hours` (24), `max-attempts` (3), `dispatch-interval-ms` (30 000).

## 8. Comunicaciones de F4 (SPEC-021)
- REST: `notices` (con `audience`, `send_email`, `delivery`), `notice-audience-preview`, `message-templates` y su `render`, `GET /api/v1/me/notices`, `email_kinds` en `notification-settings`, `GET|POST /api/v1/email-unsubscribe`; en `reporting`, `daily-ops-reports`.
- Tablas: `message_template`, `notice_recipient`, `email_kind_preference`, `email_unsubscribe_token_use` (purga a 180 días), `reservation_reminder`.
- Consume además `ReservationConfirmed|Cancelled|Changed`, `DailyOpsReportsReady` y `AiSpendThresholdReached`.
- F5 (LOTE-F5-02, DPR-091 a): `internal/booking/BookingNotices` consume `WaitlistOfferIssued`, `ReservationReleased`, `ReservationSeriesOccurrenceConflicted` y `EventRegistrationChanged` con `source_kind` `waitlist_offer`, `reservation_released`, `series_conflict` y `event_registration`. Los cuatro quedan como tipo `RESERVATION` en `NotificationStore.kindOf` (DPR-094 a): son transaccionales, sin baja en un clic y con la prioridad de las reservas. Siempre van a la bandeja; el correo exige consentimiento, el tipo activo y respeta el silencio nocturno (el de la oferta sale solo si el silencio termina antes del vencimiento). La liberación por cierre no avisa aquí, porque ya avisa `ClosureScheduled`. Prueba: `BookingNoticesTest` (una por evento y reenvío idempotente).
- Correo: plantilla única en `templates/email` (claro, oscuro y texto; hora de America/Lima); prioridad alerta, reserva, resto; `List-Unsubscribe` solo en tipos opcionales (DPR-032).
- Configuración: `spazia.notification.email.unsubscribe.parameter-prefix|active-kid`, `delivery-poll-ms`, `reminder-interval-ms`, `token-purge-cron`, `spazia.reporting.daily.*`.
- Recordatorio de reserva (DLT-044): `ReservationNotifications` crea un aviso y un correo por evento de `booking` (clave `eventId`) y planifica el único recordatorio; `ReminderRules` lo fija 24 h antes si se reservó con más de 36 h, si no 2 h antes, ninguno con menos de 2 h, y en silencio (22:00–07:00) lo adelanta o lo omite. `ReminderDispatcher` vuelve a comprobar la reserva con `ReservationLookup.confirmed` y la preferencia antes de enviar, con `SKIP LOCKED` entre réplicas.
- Baja de correos (RFC 8058, DLT-045, ADR-0020): `UnsubscribeController` (`GET` describe, `POST` desactiva el tipo y responde 204 aunque ya estuviera aplicado o la cuenta no exista); el token `v1.<kid>.<payload>.<firma>` es HMAC-SHA256 con vigencia de 60 días y comparación en tiempo constante (`HmacUnsubscribeTokens`); la clave activa firma y las anteriores siguen verificando. El token nunca se registra.
- Plantillas: `MessageTemplateController` y `NoticeTemplates` para avisos (variables validadas por `TemplateVariables`); los correos usan `templates/email` (alerta, alerta crítica, aviso, reporte, parte diario, reserva confirmada, cancelada y cambiada, recordatorio y baja). No hay correo de bienvenida.
- Pruebas: `EmailRulesTest`, `NoticeAudienceTest`, `reporting/internal/daily/DailyOpsReportTest`.
- La tarea global `daily_ops_report` (06:00 de America/Lima) la siembra la migración `V202611281500__scheduling_daily_ops_task` sin autor.

## 9. Avisos de integración y del conteo (LOTE-F4-05 y LOTE-F4-07)
| Hecho | Origen | Oyente | Destino |
|---|---|---|---|
| `WebhookDisabled` | `integration` (tipo en `shared`) | `WebhookNotifications` | Aviso en la plataforma a los administradores activos, sin correo |
| `DriftSuspected` | `occupancy` | `CountingNotices` | Aviso con enlace a dispositivos |
| `SnapshotQuotaHalfReached` | `devices` | `CountingNotices` | Aviso con enlace a la auditoría |
| `TaskRunFinished` (copia lógica fallida) | `scheduling` | `CountingNotices` | Aviso con enlace a respaldos; como la tarea es global, usa el espacio más antiguo |

En `CountingNotices` la fila de plataforma va primero (INV-10) y el correo queda pendiente solo con consentimiento y preferencia de alertas.

```mermaid
flowchart LR
  E[Evento persistido] --> L[Oyente] --> B[(notification en plataforma)] --> C{Consentimiento y preferencia}
  C -->|sí| M[Correo pendiente]
```

**Límite abierto.** Los oyentes persistidos (`@ApplicationModuleListener`) dejan su publicación en `event_publication` hasta completarla, pero el núcleo todavía no reenvía las publicaciones incompletas: no hay reenvío al arrancar ni tarea que las recorra. Si el proceso cae, o el oyente falla, entre la confirmación del hecho y su manejo, ese aviso no llega a la bandeja.

## Preguntas de defensa
1. **¿Por qué el aviso en la plataforma se inserta antes que el correo?** INV-10: la bandeja es la fuente de verdad y el correo es un canal externo que puede fallar o agotar su presupuesto; el aviso nunca depende de él.
2. **¿Cómo se evita el aviso duplicado ante la reentrega de un evento?** Índices únicos por persona, canal y episodio (`uq_notification_dedup`, `uq_notification_alert_recipient_channel`).
3. **¿Qué impide superar el presupuesto diario de correo?** Un contador atómico en `notification_email_budget` (80 por defecto); superado el tope el correo queda diferido y la bandeja sigue funcionando.
4. **¿Por qué el correo entra por un puerto?** `NotificationChannel` aísla al proveedor (ADR-0016): cambiar de proveedor o probar con el doble en memoria no toca la lógica de avisos. Ver [`NotificationChannel`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/NotificationChannel.java).
5. **¿Por qué `WebhookDisabled` vive en `shared`?** Para que `notification` reaccione sin depender de `integration`, módulo del que nadie depende. Ver [`WebhookNotifications`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/WebhookNotifications.java) y [`WebhookDisabled`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/WebhookDisabled.java); los avisos del conteo, en [`CountingNotices`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/CountingNotices.java).
6. **¿Por qué la baja responde 204 aunque la cuenta no exista?** Para no revelar si un correo tiene cuenta; el token firmado es la única credencial y repetir la baja no cambia nada (idempotencia).
7. **¿Por qué el recordatorio vuelve a comprobar la reserva al salir?** Porque entre la planificación y el envío la reserva puede cancelarse o liberarse por un cierre; se consulta a `booking` por puerto y, si ya no está confirmada, no se envía.

## 10. Comunicación de F5 (LOTE-F5-03, SPEC-026)
**Qué agrega.** Cuatro piezas en `notification/internal/`, cada una en su subpaquete, con las tablas de la migración `V202611291010__notification_f5` (fijada por LOTE-F5-01) y la tarea que siembra `V202611291130__notification_telegram_poll_task`.

| Pieza (FE) | Rutas REST | Tablas | Qué protege |
|---|---|---|---|
| Aprobación de envíos masivos (FE-34) | `GET /api/v1/send-approvals`, `POST …/{approval_id}/approve`, `POST …/{approval_id}/reject` (solo `admin`) | `send_approval` | Con más de 200 destinatarios nada se encola sin aprobación |
| Boletín programado (FE-31, NE-06) | `/api/v1/spaces/{space_id}/newsletters` (lista y alta), `GET` y `PATCH …/{newsletter_id}`, `POST …/{newsletter_id}/cancel`, `GET …/{newsletter_id}/issues` | `newsletter`, `newsletter_issue`; escribe su fila en `scheduled_task` | Una edición por ventana; un boletín cancelado no sale |
| Encuestas breves (FE-38) | `/api/v1/spaces/{space_id}/surveys` (lista, alta, `PATCH`, `publish`, `close`), `POST …/{survey_id}/responses`, `GET …/{survey_id}/results` | `survey`, `survey_question`, `survey_response`, `survey_participation` | La respuesta no se puede unir con la persona (INV-05) |
| Telegram (FE-37, D-17, SD-15) | `GET` y `DELETE /api/v1/me/telegram-link`, `POST /api/v1/me/telegram-link/code` | `telegram_link`, `telegram_link_code`, `telegram_poll_state` | Sin vínculo no se envía; el mensaje no lleva datos personales |

La tabla muestra que cada funcionalidad tiene rutas y tablas propias; solo la aprobación atraviesa a las demás, porque toda salida masiva pasa por ella.

**Aprobación de envíos.** `NoticePublisher` es la única puerta de salida de avisos y boletines: calcula la audiencia real, no la declarada (la audiencia `space_users` incluye al operador asignado, DPR-085), y, si supera 200 destinatarios, deja el sujeto en `pending_approval` y crea una fila en `send_approval` sin escribir ninguna en `notification`. `ApprovalService` aprueba o rechaza con la fila bloqueada; el rechazo devuelve el aviso a borrador. `ApprovalService.sweep` corre cada 5 min [SUPUESTO] (`spazia.notification.approval-sweep-ms`, 300 000 ms) y vence las solicitudes con 72 h o más; aprobar una vencida responde 409 `approval_not_pending`. El cliente no puede fijar `pending_approval` al crear un aviso y editar uno retenido responde 409. Cada decisión pide auditoría (`send_approval.approved`, `rejected` o `expired`).

**Boletín.** `NewsletterTaskHandler` atiende el tipo de tarea `newsletter` (D-16). `NewsletterSchedule` traduce la periodicidad semanal o mensual a una expresión de la tarea en la hora local del espacio, y `NewsletterStore` inserta la edición de cada ventana con clave única, de modo que un reintento no repite el envío. La edición pasa por la aprobación y por `Broadcasts`, que aplica el consentimiento, el silencio de 22:00 a 07:00 (la difiere a las 07:00) y el presupuesto diario de correo. Cancelar solo desactiva la tarea.

**Encuestas.** De 1 a 5 preguntas de opción única (2 a 6 opciones) o de escala de 1 a 5 [SUPUESTO], sin escala SUS (DLT-006). `SurveyParticipation` registra quién respondió, sin hora ni enlace a la respuesta; `SurveyAnswers` guarda la respuesta con un identificador aleatorio, sin persona, sesión, IP ni hora, y solo devuelve agregados. Ambas se confirman en una sola transacción, y la clave primaria de la participación rechaza la segunda respuesta (409). Con menos de 5 respuestas los resultados informan solo el total. Publicar emite `SurveyPublished` y `SurveyNotifier` avisa en la plataforma, sin correo, por lo que no requiere aprobación [SUPUESTO].

**Telegram.** El operador pide un código de un uso (10 caracteres base32 de Crockford; se guarda solo su SHA-256; como máximo 5 por hora) y lo envía al bot como `/start <código>`. La tarea global `telegram_poll` (cada minuto [SUPUESTO]) lee las novedades con `TelegramPollHandler`, vincula el chat privado y avanza el cursor en la misma transacción. `TelegramAlertListener` reacciona a `AlertChanged` (`opened`, `escalated`) y encola un mensaje por episodio para los operadores vinculados y asignados al espacio, con el título de la alerta, el nombre del espacio y un enlace. `TelegramDispatcher` envía fuera de la transacción, reintenta hasta 3 veces y descarta lo que tiene más de 24 h. El *token* se lee de SSM (`/tesis-spazia/prod/telegram/token`, por la propiedad `spazia.telegram.bot-token-secret`) y ningún error expone la dirección que lo contiene (R17). Desvincular cancela lo pendiente. El bot real depende de AA-09; sin bot configurado, la alerta sigue por la plataforma y el correo.

```mermaid
flowchart LR
  A[Aviso o edición de boletín] --> P[NoticePublisher: audiencia real]
  P -->|200 o menos| Q[(notification)]
  P -->|más de 200| S[(send_approval pendiente)]
  S -->|admin aprueba| Q
  S -->|admin rechaza| B[Borrador]
  S -->|72 h, sweep| V[Vencida]
```

**Pruebas.** `SendApprovalTest` (200 sale; 201 retenido sin filas; operador 403; vencida 409; operador asignado en la audiencia), `NewsletterDeliveryTest` (reloj fijo: una edición por ventana, diferida a las 07:00, cancelado no sale), `SurveyAnonymityTest` (segunda respuesta 409; `survey_response` sin columnas de persona ni claves foráneas salvo `survey`; sin auditoría por persona), `TelegramAlertTest` (vínculo por código, un aviso por episodio, texto sin nombre, correo ni teléfono, desvincular cancela), `NoticeApiTest` y `CommsFlowTest`. El lote suma escenarios de aceptación protegidos de FE-34 y FE-90. Vistas: `frontend/src/features/comms/` (boletines y aprobaciones), `frontend/src/features/surveys/` y la tarjeta de Telegram en `frontend/src/features/notifications/`. Especificación: [`SPEC-026`](../../specs/SPEC-026-comunicacion.md).

Preguntas de defensa de F5:
8. **¿Por qué el umbral de 200 se calcula sobre la audiencia real?** Porque la cantidad declarada puede diferir de la resolución de destinatarios; `NoticePublisher` cuenta la misma lista que recibiría el envío, así que ningún camino evita la retención. Ver [`NoticePublisher`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/NoticePublisher.java) y [`SendApprovalTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/notification/internal/SendApprovalTest.java).
9. **¿Qué pasa con una solicitud que nadie atiende?** `ApprovalService.sweep` la vence a las 72 h; el aviso no sale, el hecho queda en la auditoría y aprobarla después responde 409. Ver [`ApprovalService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/approval/ApprovalService.java).
10. **¿Cómo se garantiza que una respuesta de encuesta sea anónima?** La participación y la respuesta viven en tablas sin enlace entre sí y con accesos separados; `survey_response` no tiene columna de persona ni hora. Ver [`SurveyAnswers`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/survey/SurveyAnswers.java) y [`SurveyAnonymityTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/notification/internal/survey/SurveyAnonymityTest.java).
11. **¿Por qué Telegram se vincula por sondeo y no por *webhook*?** Así lo fija SPEC-026 R14: el sondeo programado no exige abrir en el núcleo una ruta pública entrante para el proveedor; el código de un uso, guardado como huella, impide vincular el chat a otra cuenta. Ver [`TelegramPollHandler`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/telegram/TelegramPollHandler.java).
12. **¿Qué ve el chat de Telegram?** Solo el título de la alerta, el nombre del espacio y un enlace, como el correo mínimo; nunca nombre, correo ni teléfono. Ver [`TelegramAlertTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/notification/internal/telegram/TelegramAlertTest.java).

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/`.

## 11. Avisos de incidencias y tareas (LOTE-F5-06, SPEC-029)
[`WorkNotifier`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/work/WorkNotifier.java) escucha tres hechos de `operations` y entrega bandeja y, según consentimiento, preferencia y horas de silencio, correo.

| Hecho | Destinatarios | Enlace |
|---|---|---|
| `IncidentReported` | Operadores activos asignados al espacio | `/ops/incidents` |
| `WorkItemAssigned` | La persona responsable, si sigue siendo personal del espacio | `/ops/board` |
| `WorkItemOverdue` | Etapa `reminder`: responsable u operadores; etapa `escalation`: administradores | `/ops/board` |

La tabla muestra que el destinatario se decide por rol y espacio. El aviso de incidencia lleva la categoría, no la descripción ni quién la reportó. La deduplicación usa origen, persona y canal; en las vencidas, el origen combina tarea, etapa y fecha límite, por lo que repetir el evento no duplica el aviso. No hay tablas nuevas.

Pregunta de defensa: **13. ¿Qué pasa si el aviso falla?** La tarea o la incidencia ya quedó guardada, porque el oyente actúa después de la transacción que publica el hecho; rige el límite abierto de §9 sobre publicaciones incompletas. Prueba: [`BoardFlowIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/operations/internal/board/BoardFlowIT.java).

## F5 · Cimientos (LOTE-F5-01)
La migración [`V202611291010`](../../../backend/src/main/resources/db/migration/notification/V202611291010__notification_f5.sql) crea boletín, aprobación de envíos masivos, encuestas anónimas y vínculo con Telegram. El lote publica [`TelegramChannel`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/api/TelegramChannel.java); el *token* del bot no sale del adaptador. El detalle está en la sección 10.

## CAMBIO-019 · Procedimiento en los avisos y avisos vigentes para el consejo de visita
**Qué hace (mejora 1).** El correo y el mensaje de Telegram de una alerta añaden «Qué hacer» y «Si no se atiende» cuando la regla los define; en el correo sustituyen a la fila genérica de acción recomendada y se escapan como texto; en Telegram van como texto plano. `notification` declara además la dependencia `alerting :: query` y no lee `alert_rule`. La bandeja de la plataforma no cambia.
**Justificación, marcos e indicadores.** Los de la mejora 1 en [`alerting.md`](alerting.md): la acción llega junto con el aviso. IND-20: efecto esperado ESTIMADO [NO VERIFICADO]; IND-28 no cambia su cálculo.
**Qué hace (mejora 22).** [`CurrentPublicNotices`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/CurrentPublicNotices.java) implementa `assistant.api.CurrentNotices`: entrega hasta 3 títulos de avisos publicados, no vencidos y dirigidos a todo público. La interfaz vive en `assistant` para no crear un ciclo entre módulos. Sin tablas ni eventos nuevos.

```mermaid
flowchart LR
  A[AlertChanged] --> B[Planificación del aviso]
  B --> C[Consulta del procedimiento]
  C --> D[Correo y Telegram]
```

**Configuración.** Ninguna propia: el procedimiento se escribe en la regla; correo y Telegram usan sus destinatarios y vínculos vigentes. Envío real de los textos nuevos [NO VERIFICADO].

**Preguntas de defensa.**
1. **¿Qué pasa si la regla no tiene procedimiento?** El aviso se envía como antes.
2. **¿Puede un texto del operador inyectar contenido en el correo?** Se escapa antes de componer ([`ClasspathEmailComposer`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/internal/email/ClasspathEmailComposer.java)).
3. **¿El consejo de visita puede revelar un aviso restringido?** No: la consulta excluye los avisos con audiencia específica.
