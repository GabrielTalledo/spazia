# Módulo `notification`

**Estado.** Núcleo de F3 implementado (LOTE-F3-04, SPEC-016): plataforma primero, correo con presupuesto, destinatarios por regla, centro de notificaciones, consentimiento y difusión de cierres.

## 1. Responsabilidad
Destinatarios, canales, bandeja, consentimiento y presupuesto diario de correo; el correo entra por el puerto `NotificationChannel` con un adaptador por proveedor (D-17, ADR-0016). Fuente: 06 §3. Qué no hace: no decide cuándo escala una alerta (lo hace `alerting`) ni edita reservas (`booking`).

## 2. API
- Pública: `NotificationChannel` (puerto de canal externo).
- REST: `GET /api/v1/me/notifications`, `POST /api/v1/me/notifications/{notification_id}/read`, `POST /api/v1/me/notifications/read-all`, `GET|PUT /api/v1/me/notification-settings`, `GET /api/v1/me/notification-consents`, `GET /api/v1/email-budget` (`admin`).
- Dependencias permitidas: `shared` (y `shared :: web`), `space`, `audit`, `identity`, `alerting`, `booking`, `reporting`, `operations`, `scheduling`.

## 3. Tablas
`notification` (cola de salida y bandeja), `notification_email_budget`, `channel_preference`, `notification_consent`, `notice`. Lecturas de solo consulta de `recipient_rule`, `app_user`, `space_assignment` y `reservation` en `RecipientQueries` (deuda en SPEC-016 §5).

## 4. Eventos
Consume `AlertChanged` (`opened`, `escalated`) y `ClosureScheduled` (`notify_affected`). No publica.

## 5. Invariantes
INV-10: el aviso en la plataforma se inserta antes de cualquier canal externo y el correo sale después por `EmailDispatcher`. Un aviso por persona, canal y episodio (`uq_notification_dedup`, `uq_notification_alert_recipient_channel`). Tope diario atómico.

## 6. Pruebas
`NotificationDeliveryTest` (INV-10, CP-37, CP-11, silencio, FE-32), `InboxApiTest` (FE-36, FE-30), `ResendEmailChannelTest` (doble HTTP), `ModuleBoundariesTest` (CP-03).

## 7. Configuración
`spazia.notification.email.provider` (`none` = doble en memoria, `resend`), `from`, `api-key-parameter` (nombre en SSM, nunca la clave), `daily-budget` (80), `retry-window-hours` (24), `max-attempts` (3), `dispatch-interval-ms` (30 000).

## Preguntas de defensa
1. **¿Por qué el aviso en la plataforma se inserta antes que el correo?** INV-10: la bandeja es la fuente de verdad y el correo es un canal externo que puede fallar o agotar su presupuesto; el aviso nunca depende de él.
2. **¿Cómo se evita el aviso duplicado ante la reentrega de un evento?** Índices únicos por persona, canal y episodio (`uq_notification_dedup`, `uq_notification_alert_recipient_channel`).
3. **¿Qué impide superar el presupuesto diario de correo?** Un contador atómico en `notification_email_budget` (80 por defecto); superado el tope el correo queda diferido y la bandeja sigue funcionando.
4. **¿Por qué el correo entra por un puerto?** `NotificationChannel` aísla al proveedor (ADR-0016): cambiar de proveedor o probar con el doble en memoria no toca la lógica de avisos.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/notification/`.