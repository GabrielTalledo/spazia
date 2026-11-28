# Módulo `notification`

**Estado.** Núcleo de F3 (SPEC-016), comunicaciones de F4 (LOTE-F4-04, SPEC-021), aviso de *webhook* deshabilitado (LOTE-F4-05) y avisos del conteo y de la copia lógica (LOTE-F4-07).

## 1. Responsabilidad
Destinatarios, canales, bandeja, consentimiento y presupuesto diario de correo; el correo entra por el puerto `NotificationChannel` con un adaptador por proveedor (D-17, ADR-0016). Fuente: 06 §3. Qué no hace: no decide cuándo escala una alerta (lo hace `alerting`) ni edita reservas (`booking`).

## 2. API
- Pública: `NotificationChannel` (puerto de canal externo).
- REST: `GET /api/v1/me/notifications`, `POST /api/v1/me/notifications/{notification_id}/read`, `POST /api/v1/me/notifications/read-all`, `GET|PUT /api/v1/me/notification-settings`, `GET /api/v1/me/notification-consents`, `GET /api/v1/email-budget` (`admin`).
- Dependencias permitidas: `shared` (y `shared :: web`), `space`, `audit`, `identity`, `alerting`, `booking`, `reporting`, `operations`, `scheduling`, `assistant`, `devices`, `occupancy`.

## 3. Tablas
`notification` (cola de salida y bandeja), `notification_email_budget`, `channel_preference`, `notification_consent`, `notice`. Lecturas de solo consulta de `recipient_rule`, `app_user` y `space_assignment` en `RecipientQueries` (deuda en SPEC-016 §5). Las reservas se leen por el puerto `booking.ReservationLookup` (audiencias, titulares de un cierre y la reserva que relee el recordatorio) y los favoritos por `identity.FavoriteSpaces`; `notification` no lee tablas de `booking`.

## 4. Eventos
Consume `AlertChanged` (`opened`, `escalated`), `ClosureScheduled` (`notify_affected`) y los eventos de F4 (§8 y §9). No publica.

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

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/`.