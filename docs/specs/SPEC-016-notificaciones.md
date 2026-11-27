# SPEC-016 · Notificaciones: plataforma primero, correo con presupuesto y destinatarios por regla

| Campo | Valor |
|---|---|
| **Fase** | F3 (LOTE-F3-04) |
| **Estado** | implementada (núcleo); interfaz en curso |
| **FE** | FE-108, FE-36, FE-30, FE-32, FE-109; desbloquea FE-09 |
| **RF** | RF-11 (textos), RF-13 |
| **RNF** | RNF-11 (costo: tope diario de correo) |
| **D** | D-17, D-25 |
| **INV** | INV-10, INV-05 |
| **PV/CP** | CP-11, CP-37 |
| **SD** | SD-09 (tres reintentos con espera exponencial) |
| **Deltas activos** | DLT-015 |
| **Fuentes leídas íntegras** | 03 D-17, 03 F-02, 03 invariantes (INV-10), 02 §4.1 (RF-11, RF-13), 02 §5.2, §5.4 y §5.6, 04 Anexo 04-A (CP-11, CP-37), 05 §8 (RG-04), DLT-015, ADR-0016 |

## 1. Requisitos

**Historias por rol.** Como `operator` o `admin`, quiero recibir una sola vez cada alerta de mis espacios, por el canal de mi regla y sin avisos nocturnos de severidad baja o media, para atenderla sin fatiga (NE-06). Como `user`, quiero enterarme de que un cierre liberó mi reserva por mi canal preferido (NE-03) y leer mis avisos en un centro de notificaciones.

- **R1.** Cuando una alerta se abre o escala, el sistema debe registrar el aviso en la plataforma para cada destinatario de sus reglas antes de llamar a cualquier canal externo (INV-10).
- **R2.** Cuando una regla pide correo, el sistema debe encolarlo solo si la persona tiene consentimiento vigente (FE-30, DLT-015).
- **R3.** Cuando el presupuesto diario (80 por defecto, `spazia.notification.email.daily-budget`) se agota, el correo debe quedar `pending_budget` hasta el día siguiente de Lima y fallar si no sale en 24 h desde su creación; el aviso sigue en la plataforma (CP-37).
- **R4.** Cuando el proveedor falla, el sistema debe reintentar hasta 3 veces con espera exponencial (2 y 4 min) dentro de la misma ventana de 24 h.
- **R5.** Una persona recibe un solo aviso por canal y episodio, aunque varias reglas o el escalamiento la elijan (CP-11); sus correos pendientes de varios espacios salen en un solo mensaje con `digest_id`.
- **R6.** Durante el silencio de la regla (22:00 a 07:00 por defecto, zona del espacio) el correo de severidad baja o media espera al fin del silencio; la alta nunca espera.
- **R7.** Cuando `booking` publica `ClosureScheduled` con aviso, cada titular de una reserva liberada recibe un aviso en la plataforma y, si prefiere correo y consintió, un correo (FE-32, FE-09).
- **R8.** La bandeja muestra solo los avisos propios de la plataforma, con origen (`source_kind`, `source_id`), lectura individual y masiva (FE-36).
- **R9.** Los textos de recomendaciones solo aceptan variables conocidas y se aplican sin desplegar (FE-109).

**Criterios de aceptación.** Cubiertos por `NotificationDeliveryTest` (R1 a R7), `InboxApiTest` (R2 vía 422, R8), `ResendEmailChannelTest` (adaptador) `TextTemplateTest` y `RecommendationTextsApiTest` (R9: `PUT …/recommendation-texts` responde 400 ante una variable desconocida y `GET …/recommendations` aplica el texto con `TextTemplate.render`).

**Fuera de alcance.** Envío real por el proveedor [NO VERIFICADO] hasta AA-06 y DAT-02; Telegram, nodo y *webhook* como canales (F4); avisos públicos y boletín (FE-28, FE-31).

## 2. Diseño

- **Contratos.** Sin cambios: OpenAPI 1.6.0 (`/api/v1/me/notifications`, `…/{notification_id}/read`, `…/read-all`, `/api/v1/me/notification-settings`, `/api/v1/me/notification-consents`, `/api/v1/email-budget`).
- **Módulos.** API pública: puerto `notification.NotificationChannel`. Internos: `NotificationPlanner`, `EmailDispatcher` (cola de salida, pasada cada 30 s), `QuietHours`, `RecipientQueries`, `NotificationStore`, `InboxStore`, adaptadores `ResendEmailChannel` e `InMemoryEmailChannel` (elegidos por `spazia.notification.email.provider`).
- **Datos.** Migraciones de LOTE-F3-01 (`V202611261310`); presupuesto atómico con `INSERT … ON CONFLICT (day) DO UPDATE … WHERE used < daily_limit`; reclamo con `FOR UPDATE SKIP LOCKED` (varias réplicas).
- **Eventos.** Consume `alerting.AlertChanged` (`opened` → etapa inicial, `escalated` → escalamiento; el reloj de 30 min vive en `alerting`) y `booking.ClosureScheduled`, con `@ApplicationModuleListener` (después del *commit*, transacción propia, registro de publicaciones).
- **Seguridad.** Bandeja y preferencias solo de la persona en sesión (otra persona → 404); presupuesto solo `admin`. La clave del proveedor se lee de SSM por nombre de parámetro al primer envío.

## 5. Deudas

- `RecipientQueries` lee en solo consulta `recipient_rule`, `app_user`, `space_assignment` y `reservation` (precedente: `devices.NodeStore`). Pasarlas a interfaces públicas de `alerting`, `identity` y `booking`.
- Envío al menos una vez: si la réplica cae tras enviar y antes de marcar, el correo se repite al vencer la concesión de 10 min.
