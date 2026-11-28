# SPEC-021 · Comunicaciones y correos: avisos con audiencia, plantillas, inicio, correos de reserva y alerta, recordatorios, baja en un clic y parte diario

| Campo | Valor |
|---|---|
| **Fase** | F4 (contratos en LOTE-F4-01; implementación en LOTE-F4-04) |
| **Estado** | borrador |
| **FE** | FE-28, FE-29, FE-33, FE-35, FE-99, FE-113; CAMBIO-007: FE-200, FE-201, FE-202 y FE-04 (adelantada de F5) |
| **RF** | RF-12 (avisos y notificaciones), RF-20 |
| **RNF** | RNF-11, RNF-14, RNF-17 |
| **D** | D-17 (presupuesto diario de 80 correos sobre 100/día del proveedor), D-25 |
| **INV** | INV-10 (todo aviso queda en la plataforma aunque el correo falle), INV-05, INV-09 (el parte sale sin IA) |
| **PV/CP** | CP-35 (el aviso llega a su audiencia y vence en el tablero), CP-37 |
| **SD** | SD-08 (secretos en SSM) |
| **SR** | SR-06 (deduplicación e idempotencia con `Idempotency-Key` = `digest_id` o clave de la notificación), SR-09 (releer la clave de SSM ante 401/403) |
| **Deltas activos** | DLT-015 (silencio 22:00–07:00 Lima; alta severidad nunca se silencia; correo solo con consentimiento; `pending_budget`), DLT-044 (propuesto, CAMBIO-007), DLT-045 (baja con token firmado), DLT-037 |
| **Fuentes leídas íntegras** | 02 §5 filas FE-04, FE-28, FE-29, FE-33, FE-35, FE-99, FE-113; 03 D-17; DELTAS DLT-015, DLT-044, DLT-045; `.dev/cambios/CAMBIO-007/impacto.md`; `docs/research/F4-correos.md` (15 reglas); SPEC-016 (notificaciones de F3); SPEC-019 y SPEC-020 (interruptores, narrador) |

Decisión del orquestador aplicada (va a DPR): las cabeceras `List-Unsubscribe` y `List-Unsubscribe-Post: List-Unsubscribe=One-Click` (RFC 8058) van solo en los correos opcionales, por tipo; las confirmaciones, cambios y cancelaciones de reserva y las alertas críticas son transaccionales y no las llevan; todos los correos llevan en el pie un enlace a las preferencias y su versión en texto plano. [SUPUESTO] = valor decidido sin cifra en el diseño.

## 1. Requisitos

**Historias por rol.**
- Como `user`, quiero ver en el inicio el estado de mis espacios favoritos, mis próximas reservas y los avisos vigentes; recibir la confirmación y un recordatorio de mi reserva, y dejar de recibir un tipo de correo con un clic.
- Como `operator`, quiero publicar avisos con plantillas a una audiencia calculada por el servidor, ver cuántos llegaron, fallaron o rebotaron, y recibir cada mañana un parte con cifras comprobadas.
- Como `admin`, quiero que los correos respeten el presupuesto diario con prioridades y que nada importante dependa del correo.

**Requisitos (EARS).**
- **R1 (FE-99).** Cuando una persona con sesión abre `/`, la web debe componer el inicio con sus espacios favoritos (hasta 6) y su condición actual (`/space-conditions`), sus próximas reservas (`/me/reservations` desde ahora, 3 primeras) y sus avisos vigentes (`/me/notices`); sin favoritos, invita a elegirlos desde el mapa.
- **R2.** Cuando la persona guarda sus favoritos, el sistema debe aceptar de 0 a 6 espacios visibles para ella, sin repetidos, en el orden enviado.
- **R3 (FE-28).** Mientras un aviso está `published` y `expires_at` no pasó, el sistema debe mostrarlo en el tablero `/notices` y en `/me/notices` a quien vea el espacio (audiencia nula) o a quien esté en su audiencia materializada; al vencer deja de mostrarse sin intervención.
- **R4 (FE-29).** Cuando un `operator` o `admin` publica un aviso con audiencia, el sistema debe calcular en el servidor los destinatarios: `space_users` = quienes tienen el espacio como favorito, o una reserva en los últimos 180 días [SUPUESTO], o son `operator` asignados; `reservation_range` = quienes tienen una reserva `confirmed` del espacio que se cruza con `[from, to)`. Solo cuentan cuentas `active`. El resultado queda en `notice_recipient` y cada destinatario recibe una notificación de plataforma (INV-10) y, si `send_email` y su preferencia lo permiten, un correo.
- **R5.** Antes de publicar, el sistema debe ofrecer la vista previa de la audiencia con el número de destinatarios y de correos previstos, sin nombres.
- **R6 (FE-33).** Cuando se crea, edita o usa una plantilla, el sistema debe validar que solo use variables `{{nombre}}` del conjunto cerrado y que el aviso aporte todas las que usa; si no, 400 con la lista de variables desconocidas o faltantes. El texto final se escapa al renderizar el correo.
- **R7 (FE-35).** El sistema debe informar por aviso: destinatarios, entregados y leídos en la plataforma, correos enviados, fallidos, rebotados (o «sin dato» si el proveedor no lo informa), pendientes por presupuesto y omitidos por preferencia.
- **R8 (FE-200).** Cuando se envía un correo de alerta, debe contener fecha y hora de Lima legibles, espacio, severidad con texto (no solo color), descripción, acción recomendada y un único botón a la alerta; las alertas de severidad alta usan la plantilla crítica, no se silencian y no son configurables.
- **R9 (FE-201).** Cuando `booking` confirma, cancela o cambia una reserva, el sistema debe enviar el correo correspondiente con espacio, fecha y franja de Lima, aforo, condición prevista (`booking.ExpectedCondition`) y, en la cancelación, el motivo legible (por la persona, por el operador o por un cierre); uno por evento (deduplicado por el identificador del evento).
- **R10 (FE-04).** Cuando se confirma una reserva, el sistema debe programar un solo recordatorio: 24 h antes si se reservó con más de 36 h de anticipación, 2 h antes en otro caso, y ninguno si faltan menos de 2 h. Si el momento cae en el silencio de 22:00–07:00, se adelanta al último instante permitido antes del silencio cuando aún quedan ≥ 2 h para el inicio; si no, se omite [SUPUESTO]. No se envía si la reserva se canceló, si la persona desactivó el tipo `reminder` o si el uso del día del presupuesto de correo supera el 80 %: se omite (`skipped_budget`), no se difiere.
- **R11 (D-17, DLT-015).** Cuando el presupuesto diario se agota, los correos pendientes salen al día siguiente en orden de prioridad: `alert_critical` 1, `alert` 2, `reservation` 3, `notice` 4, `report` 5, `daily_ops` 6, `reminder` 7; la plataforma recibe todo al instante (INV-10).
- **R12 (FE-202).** El sistema debe enviar correo solo si hay consentimiento de correo vigente y el tipo está activo en las preferencias; `/profile` permite activar o desactivar cada tipo configurable.
- **R13 (FE-202, DLT-045).** Cuando un correo es opcional (`alert` no crítica, `notice`, `report`, `daily_ops`, `reminder`), el sistema debe incluir `List-Unsubscribe: <https://{host}/api/v1/email-unsubscribe?token=…>` y `List-Unsubscribe-Post: List-Unsubscribe=One-Click`, y en el pie un enlace «Dejar de recibir este tipo de correo» a `/email/unsubscribe?token=…`. Los correos `reservation` y `alert_critical` no llevan esas cabeceras. Todos llevan en el pie el enlace a las preferencias.
- **R14.** Cuando llega `POST /api/v1/email-unsubscribe` con un token válido, el sistema debe desactivar al instante el tipo del token para esa persona, sin sesión ni *cookies*, y responder 204 aunque ya estuviera aplicado o la cuenta ya no exista (efecto único). Un `GET` nunca da de baja. Sin `token` en la consulta (ausente o vacío), `GET` y `POST` responden 401 `invalid_signature` antes de validar la petición; un `token` presente y mal formado responde 400 `malformed_token`.
- **R15 (FE-113).** Cada día a las 06:00 de Lima [SUPUESTO], el sistema debe generar por espacio activo un parte operativo con hechos del día anterior y del día (ocupación pico, reservas, inasistencias, alertas por severidad, completitud de datos, estado del nodo, reservas previstas, condición prevista, cierres y mantenimientos) obtenidos con los mismos servicios de consulta que usan T-13, T-14, T-15, T-16 y la condición prevista; con `ai_daily_ops` efectivo, agrega una narración en la que toda cifra está verificada contra los hechos y se descarta todo párrafo con una cifra no verificada.
- **R16.** Cuando terminan los partes del día, el sistema debe enviar a cada `operator` un solo correo y una notificación con los partes de sus espacios asignados, y a cada `admin` uno con todos; sin IA o con el proveedor caído, el parte sale con la plantilla y sin narración (INV-09).
- **R17.** Todo correo debe ser `multipart/alternative` con HTML de estilos en línea y tablas de 600 px, modo oscuro (`color-scheme` y `prefers-color-scheme`), versión de texto plano equivalente, título → tabla de datos → una acción, sin imágenes necesarias, sin identificadores internos, con contraste suficiente en claro y oscuro y con los datos de usuarios escapados.
- **R18 (SR-06, SR-09).** El sistema debe enviar cada correo con `Idempotency-Key` igual a la clave estable de la notificación (o `digest_id` del resumen) y, ante 401 o 403 del proveedor, releer la clave de SSM una vez antes de marcar la falla.

**Criterios de aceptación.**
- **R2.** Dados 7 espacios, cuando se guardan, entonces 400 `too_many_favorites`; un espacio invisible → 404.
- **R3/CP-35.** Dado un aviso publicado con `expires_at` en 1 min, cuando pasa ese minuto, entonces desaparece de `/notices` y de `/me/notices` sin intervención.
- **R4/CP-35.** Dados tres usuarios (favorito, reserva en el rango, sin relación), cuando se publica un aviso `reservation_range`, entonces solo el segundo queda en `notice_recipient`; con `space_users`, los dos primeros.
- **R6.** Dada una plantilla con `{{fecha_inicio}}` (desconocida), cuando se guarda, entonces 400 `unknown_variable`; dado un aviso que usa una plantilla con `{{reason}}` sin aportarla, entonces 400 `missing_variable`.
- **R7.** Dado un aviso con 3 correos (uno enviado, uno fallido y uno diferido), cuando se consulta, entonces `delivery` informa 1, 1 y 1.
- **R9.** Dado `ReservationConfirmed` entregado dos veces, cuando se procesa, entonces hay un solo correo (UNIQUE por evento).
- **R10.** Dada una reserva creada 40 h antes de su inicio a las 10:00, entonces el recordatorio queda a las 10:00 del día anterior; creada 30 h antes con inicio a las 08:00, el recordatorio caería a las 06:00 (silencio) y se adelanta a las 21:59 del día anterior; creada 1 h antes, ninguno (`skipped_late`). Con el uso del día en 65 de 80, se omite (`skipped_budget`).
- **R13.** Dado un parte diario y una confirmación de reserva, cuando se inspeccionan las cabeceras, entonces el primero tiene ambas cabeceras y el segundo ninguna; ambos tienen el enlace a las preferencias y parte `text/plain`.
- **R14.** Dado un token válido del tipo `daily_ops`, cuando se envía el POST dos veces sin *cookies*, entonces ambas responden 204 y el tipo queda desactivado; un token con firma alterada → 401; vencido → 401; `kid` desconocido → 404; `GET /email/unsubscribe` sin confirmar no cambia nada.
- **R15/R16.** Dado `ai_daily_ops` apagado, cuando corre la tarea, entonces cada `operator` recibe un correo con los hechos y sin narración; con el modelo falso que inventa una cifra, ese párrafo no aparece.
- **R17.** Dado cualquier correo de la plataforma, cuando se valida, entonces no contiene UUID, `result_id` ni códigos internos y el texto plano contiene los mismos datos que el HTML.

**Fuera de alcance.** Recepción de rebotes por *webhook* entrante (se consulta el estado del envío); SMS y *push*; edición de avisos ya enviados por correo (se publica otro).

## 2. Diseño

### 2.1 Contratos (cerrados; `spazia-api` 1.11.0, aditivo)

Todas las operaciones llevan etiqueta, `x-roles` y 400, 401, 403, 404 con `application/problem+json`; 409 → `Conflict`, 429 → `TooManyRequests` con `Retry-After`.

**Esquema de seguridad nuevo** (en `components/securitySchemes`):

```yaml
unsubscribe_token:
  type: apiKey
  in: query
  name: token
  description: Token firmado de baja de un tipo de correo (ADR-0020). No usa sesión ni cookies; se redacta de los registros.
```

**Operaciones nuevas.**

| operationId | Método y ruta | Tag | x-roles | security | Petición | 2xx | Errores y `code` |
|---|---|---|---|---|---|---|---|
| `getMyFavoriteSpaces` | GET `/api/v1/me/favorite-spaces` | identity | user, operator, admin | session | — | 200 `FavoriteSpaceList` | 400, 401, 403, 404 |
| `setMyFavoriteSpaces` | PUT `/api/v1/me/favorite-spaces` | identity | user, operator, admin | session | `FavoriteSpacesWrite` | 200 `FavoriteSpaceList` | 400 (`too_many_favorites`, `duplicate_space`), 401, 403, 404 (espacio invisible) |
| `listMyNotices` | GET `/api/v1/me/notices` (query `space_id` opcional; `limit` 1..50, por omisión 20) | notification | user, operator, admin | session | — | 200 `MyNoticeList` | 400, 401, 403, 404 |
| `previewNoticeAudience` | POST `/api/v1/spaces/{space_id}/notice-audience-preview` | notification | operator, admin | session | `NoticeAudience` | 200 `NoticeAudiencePreview` | 400 (`invalid_range`), 401, 403, 404 |
| `listMessageTemplates` | GET `/api/v1/spaces/{space_id}/message-templates` | notification | operator, admin | session | — | 200 `{items: MessageTemplate[]}` | 400, 401, 403, 404 |
| `createMessageTemplate` | POST `/api/v1/spaces/{space_id}/message-templates` | notification | operator, admin | session | `MessageTemplateWrite` | 201 `MessageTemplate` | 400 (`unknown_variable`), 401, 403, 404, 409 (`template_name_taken`) |
| `updateMessageTemplate` | PATCH `/api/v1/spaces/{space_id}/message-templates/{template_id}` | notification | operator, admin | session | `MessageTemplatePatch` | 200 `MessageTemplate` | 400 (`unknown_variable`), 401, 403, 404, 409 (`template_name_taken`) |
| `deleteMessageTemplate` | DELETE `/api/v1/spaces/{space_id}/message-templates/{template_id}` | notification | operator, admin | session | — | 204 | 400, 401, 403, 404 |
| `renderMessageTemplate` | POST `/api/v1/spaces/{space_id}/message-templates/{template_id}/render` | notification | operator, admin | session | `TemplateVariables` | 200 `RenderedMessage` | 400 (`missing_variable`, `invalid_variable_value`), 401, 403, 404 |
| `describeEmailUnsubscribe` | GET `/api/v1/email-unsubscribe` | notification | user | unsubscribe_token | — | 200 `EmailUnsubscribeInfo` | 400 (`malformed_token`), 401 (`invalid_signature`, `token_expired`), 403 (`kind_not_unsubscribable`), 404 (`unknown_key`), 429 |
| `unsubscribeEmail` | POST `/api/v1/email-unsubscribe` | notification | user | unsubscribe_token | `application/x-www-form-urlencoded` `EmailUnsubscribeForm` | 204 | 400 (`malformed_token`, `malformed_body`), 401 (`invalid_signature`, `token_expired`), 403 (`kind_not_unsubscribable`), 404 (`unknown_key`), 429 |
| `listDailyOpsReports` | GET `/api/v1/spaces/{space_id}/daily-ops-reports` (query `from`, `to` date, ≤ 31 días) | reporting | operator, admin | session | — | 200 `{items: DailyOpsReportSummary[]}` | 400, 401, 403, 404 |
| `getDailyOpsReport` | GET `/api/v1/spaces/{space_id}/daily-ops-reports/{report_date}` | reporting | operator, admin | session | — | 200 `DailyOpsReport` | 400, 401, 403, 404 |

Parámetros nuevos: `template_id` (uuid), `report_date` (date). `describeEmailUnsubscribe` no tiene efectos (alimenta la página de confirmación). Ambas operaciones de baja tienen `security: [{unsubscribe_token: []}]`, sin `public` en `x-roles`, por lo que el arnés no las trata como anónimas y CP-01 no cambia; quedan fuera de la protección CSRF de sesión (no hay sesión) y con límite de 10 por minuto por IP [SUPUESTO]. El `token` se redacta en registros y trazas.

**Esquemas nuevos.**

```yaml
FavoriteSpacesWrite:
  type: object
  additionalProperties: false
  required: [space_ids]
  properties:
    space_ids: {type: array, maxItems: 6, uniqueItems: true, items: {type: string, format: uuid}}
FavoriteSpaceList:
  type: object
  required: [items]
  properties:
    items:
      type: array
      maxItems: 6
      items:
        type: object
        required: [space_id, name, position]
        properties:
          space_id: {type: string, format: uuid}
          name: {type: string, maxLength: 120}
          position: {type: integer, minimum: 1, maximum: 6}
MyNoticeList:
  type: object
  required: [items]
  properties:
    items:
      type: array
      items:
        type: object
        required: [notice_id, space_id, space_name, kind, title, body, published_at, expires_at]
        properties:
          notice_id: {type: string, format: uuid}
          space_id: {type: string, format: uuid}
          space_name: {type: string, maxLength: 120}
          kind: {type: string, enum: [info, closure, maintenance, event]}
          title: {type: string, maxLength: 120}
          body: {type: string, maxLength: 2000}
          published_at: {type: string, format: date-time}
          expires_at: {type: [string, 'null'], format: date-time}
NoticeAudience:
  type: object
  additionalProperties: false
  required: [kind]
  properties:
    kind: {type: string, enum: [space_users, reservation_range]}
    from: {type: string, format: date-time}   # requerido si kind = reservation_range
    to: {type: string, format: date-time}     # requerido; to > from; to - from ≤ 31 días
NoticeAudiencePreview:
  type: object
  required: [recipient_count, email_count]
  properties:
    recipient_count: {type: integer, minimum: 0}
    email_count: {type: integer, minimum: 0}
    over_budget: {type: boolean, description: email_count supera el saldo del día.}
DeliveryStats:
  type: object
  readOnly: true
  required: [recipients, platform_delivered, platform_read, email_sent, email_failed, email_bounced, email_pending, email_skipped]
  properties:
    recipients: {type: integer, minimum: 0}
    platform_delivered: {type: integer, minimum: 0}
    platform_read: {type: integer, minimum: 0}
    email_sent: {type: integer, minimum: 0}
    email_failed: {type: integer, minimum: 0}
    email_bounced: {type: [integer, 'null'], minimum: 0, description: null = el proveedor no informó.}
    email_pending: {type: integer, minimum: 0}
    email_skipped: {type: integer, minimum: 0}
MessageTemplate:
  type: object
  required: [template_id, name, kind, title_template, body_template, variables, updated_at]
  properties:
    template_id: {type: string, format: uuid}
    name: {type: string, minLength: 1, maxLength: 80}
    kind: {type: string, enum: [info, closure, maintenance, event]}
    title_template: {type: string, minLength: 1, maxLength: 160}
    body_template: {type: string, minLength: 1, maxLength: 2400}
    variables: {type: array, items: {$ref: '#/components/schemas/TemplateVariableName'}, readOnly: true}
    updated_at: {type: string, format: date-time}
MessageTemplateWrite:
  type: object
  additionalProperties: false
  required: [name, kind, title_template, body_template]
  properties:
    name: {type: string, minLength: 1, maxLength: 80}
    kind: {type: string, enum: [info, closure, maintenance, event]}
    title_template: {type: string, minLength: 1, maxLength: 160}
    body_template: {type: string, minLength: 1, maxLength: 2400}
MessageTemplatePatch:
  type: object
  additionalProperties: false
  minProperties: 1
  properties: # mismas propiedades que MessageTemplateWrite, todas opcionales
    name: {type: string, minLength: 1, maxLength: 80}
    kind: {type: string, enum: [info, closure, maintenance, event]}
    title_template: {type: string, minLength: 1, maxLength: 160}
    body_template: {type: string, minLength: 1, maxLength: 2400}
TemplateVariableName:
  type: string
  enum: [space_name, date, start_time, end_time, reason, alternative_space, contact]
TemplateVariables:
  type: object
  additionalProperties: false
  required: [variables]
  properties:
    variables:
      type: object
      propertyNames: {$ref: '#/components/schemas/TemplateVariableName'}
      additionalProperties: {type: string, minLength: 1, maxLength: 200}
RenderedMessage:
  type: object
  required: [title, body]
  properties:
    title: {type: string, maxLength: 120}
    body: {type: string, maxLength: 2000}
EmailKindPreference:
  type: object
  required: [kind, enabled, configurable]
  properties:
    kind: {$ref: '#/components/schemas/EmailKind'}
    enabled: {type: boolean}
    configurable: {type: boolean, readOnly: true}
EmailKind:
  type: string
  enum: [alert_critical, alert, reservation, notice, report, daily_ops, reminder]
EmailUnsubscribeInfo:
  type: object
  required: [kind, already_applied]
  properties:
    kind: {$ref: '#/components/schemas/EmailKind'}
    already_applied: {type: boolean}
EmailUnsubscribeForm:
  type: object
  additionalProperties: false
  required: [List-Unsubscribe]
  properties:
    List-Unsubscribe: {type: string, const: One-Click}
DailyOpsReportSummary:
  type: object
  required: [report_date, status, narrative_status, generated_at]
  properties:
    report_date: {type: string, format: date}
    status: {type: string, enum: [ready, partial]}
    narrative_status: {type: string, enum: [ok, ai_disabled, ai_unavailable, budget_exhausted, omitted]}
    generated_at: {type: string, format: date-time}
DailyOpsReport:
  allOf:
  - $ref: '#/components/schemas/DailyOpsReportSummary'
  - type: object
    required: [space_id, space_name, sections, narrative]
    properties:
      space_id: {type: string, format: uuid}
      space_name: {type: string, maxLength: 120}
      sections:
        type: array
        items:
          type: object
          required: [section, label, facts]
          properties:
            section: {type: string, enum: [yesterday, today]}
            label: {type: string, maxLength: 80}
            facts:
              type: array
              items:
                type: object
                required: [label, value, unit, text]
                properties:
                  label: {type: string, maxLength: 120}
                  value: {type: [number, 'null']}
                  unit: {type: [string, 'null'], maxLength: 16}
                  text: {type: [string, 'null'], maxLength: 300}
      narrative:
        anyOf:
        - type: 'null'
        - type: array
          maxItems: 4
          items:
            type: object
            required: [text]
            properties:
              text: {type: string, maxLength: 800}
```

Texto de las variables (FE-33): `space_name`, `date` (fecha legible), `start_time`, `end_time` (hora de Lima «10:00»), `reason`, `alternative_space`, `contact`. Sintaxis `{{nombre}}` sin espacios; cualquier otra secuencia `{{…}}` → `unknown_variable`; el `Problem.errors[]` lista cada variable con `field = "variables.<nombre>"`.

**Esquemas existentes que cambian (opcionales).**
- `Notice`: `audience` (`NoticeAudience` | null; null = tablero para quien ve el espacio, sin correo ni notificación individual), `send_email` (boolean, por omisión `false`; `true` exige `audience`, si no 400 `email_requires_audience`), `template_id` (uuid | null), `variables` (`TemplateVariables.variables` | null), `origin` (`manual | closure | task`, `readOnly`), `delivery` (`DeliveryStats` | null, `readOnly`; null mientras sea `draft`). Con `template_id`, el servidor renderiza `title` y `body` desde la plantilla y las variables (400 `missing_variable`). `audience`, `send_email` y `variables` no se editan una vez `published` (409 `notice_already_sent`).
- `listNotices`: parámetros nuevos `status` (`draft | published | archived`) e `include_expired` (boolean, por omisión `false`).
- `NotificationSettings`: `email_kinds` (`EmailKindPreference[]`, los 7 tipos). `NotificationSettingsWrite`: `email_kinds` (`[{kind, enabled}]`, `additionalProperties: false`); un tipo no configurable con `enabled = false` → 400 `kind_not_configurable`.
- `Notification.source_kind`: agrega `reminder`, `daily_ops`, `reservation_event`.

Tipos y configurabilidad: `alert_critical` (no configurable, sin cabeceras de baja), `alert` (configurable, opcional), `reservation` (configurable desde preferencias, transaccional: sin cabeceras), `notice`, `report`, `daily_ops` (solo `operator` y `admin`) y `reminder` (configurables y opcionales). Todos activos por omisión.

### 2.2 Módulos y puertos Java

Los tipos públicos de esta sección viven en el paquete base de cada módulo y los crea LOTE-F4-01 parte B (como los de SPEC-019 y SPEC-020); su implementación es de LOTE-F4-04. Dependencias: `notification` ya permite `booking`, `reporting` e `identity`; agrega `assistant` (SPEC-019). `reporting` no depende de `notification`.

```java
// booking (paquete base) — eventos (publicación desde booking.internal en LOTE-F4-04)
public record ReservationConfirmed(UUID eventId, UUID reservationId, UUID spaceId, UUID userId, Instant startsAt,
                                   Instant endsAt, int partySize, Instant bookedAt) {}
public record ReservationCancelled(UUID eventId, UUID reservationId, UUID spaceId, UUID userId, Instant startsAt,
                                   Instant endsAt, CancelledBy cancelledBy, String reason /* legible o null */, Instant cancelledAt) {
  public enum CancelledBy { USER, OPERATOR, CLOSURE, SYSTEM }
}
/** Se declara ahora; hoy no hay operación que cambie una reserva: lo publicará la que se agregue. */
public record ReservationChanged(UUID eventId, UUID reservationId, UUID spaceId, UUID userId, Instant previousStartsAt,
                                 Instant previousEndsAt, Instant startsAt, Instant endsAt, int partySize, Instant changedAt) {}

// identity (paquete base)
public interface FavoriteSpaces {
  List<UUID> favoritesOf(UUID userId);
  /** Usuarios activos con el espacio como favorito (audiencia FE-29). */
  Set<UUID> usersFavoriting(UUID spaceId);
}

// reporting (paquete base)
public record DailyOpsReportsReady(UUID runId /* UUID.nameUUIDFromBytes("daily_ops:" + reportDate) */, LocalDate reportDate,
                                   List<UUID> dailyOpsReportIds, Instant occurredAt) {}
public interface DailyOpsReports {
  /** Para componer el correo: hechos y narración ya verificados, por espacio. */
  List<DailyOpsView> byIds(List<UUID> dailyOpsReportIds);
  record DailyOpsView(UUID dailyOpsReportId, UUID spaceId, String spaceName, LocalDate reportDate,
                      List<Section> sections, List<String> narrative /* vacío sin IA */) {}
  record Section(String section, String label, List<FactLine> facts) {}
  record FactLine(String label, String formattedValue) {}
}

// notification (paquete base) — ampliación aditiva de NotificationChannel
public interface NotificationChannel {
  String channel();
  void send(Message message); // existente
  record Message(String to, String subject, String text, String html) { /* existente */ }
  record Envelope(String to, String subject, String text, String html,
                  Map<String, String> headers /* solo List-Unsubscribe y List-Unsubscribe-Post */, String idempotencyKey) {}
  record SendResult(String providerMessageId /* null si el canal no lo informa */) {}
  enum DeliveryStatus { PENDING, DELIVERED, BOUNCED, COMPLAINED, UNKNOWN }
  default SendResult send(Envelope envelope) {
    send(new Message(envelope.to(), envelope.subject(), envelope.text(), envelope.html()));
    return new SendResult(null);
  }
  default Optional<DeliveryStatus> deliveryStatus(String providerMessageId) { return Optional.empty(); }
  class DeliveryFailed extends RuntimeException { /* existente */ }
}

// notification.internal.email
interface EmailComposer {
  ComposedEmail compose(EmailKind kind, String templateCode, Locale locale, Map<String, Object> model, Optional<String> unsubscribeToken);
  record ComposedEmail(String subject, String html, String text, Map<String, String> headers) {}
}
interface UnsubscribeTokens {
  String issue(UUID userId, EmailKind kind, Instant now);
  Verified verify(String token, Instant now); // lanza MalformedToken (400), InvalidToken (401), UnknownKey (404)
  record Verified(UUID userId, EmailKind kind, String tokenHash) {}
}
```

Plantillas (`backend/src/main/resources/notification/email/`): `layout.html` y `layout.txt` (pie con preferencias y, si aplica, baja), y por código `alert_raised`, `alert_critical`, `reservation_confirmed`, `reservation_cancelled`, `reservation_changed`, `reservation_reminder`, `notice_published`, `report_ready`, `daily_ops`, cada una `.html` y `.txt`. Motor propio mínimo con escape HTML obligatorio de toda variable; fechas con `DateTimeFormatter` en `es-PE` y `America/Lima` («sábado 5 de diciembre, 10:00–11:30»). Remitente y dominio con SPF, DKIM y DMARC (verificación en LOTE-F4-04, [NO VERIFICADO] hoy).

Flujos (`notification/internal/**`):
- Consumidores `@ApplicationModuleListener` de `ReservationConfirmed`, `ReservationCancelled`, `ReservationChanged` (`source_kind = reservation_event`, `source_id = eventId`), de `DailyOpsReportsReady` (`source_kind = daily_ops`, `source_id = runId`) y de `AiSpendThresholdReached` (`source_kind = system`, tipo `alert`).
- `ReminderPlanner` al confirmar: crea `reservation_reminder` con `due_at` según R10; al cancelar, `skipped_cancelled`. `ReminderDispatcher` cada 5 min (`ShedLock`): toma los `scheduled` con `due_at ≤ now`, vuelve a comprobar estado de la reserva, preferencia y uso del día (> 80 % → `skipped_budget`) y crea la notificación (`source_kind = reminder`, `source_id = reservation_id`).
- Envío: orden por `priority` y `next_attempt_at`; tasa ≤ 10 por segundo al proveedor; `Idempotency-Key` = `sha256(source_kind|source_id|recipient_id|channel)` o `digest_id`; 401/403 → relee la clave de SSM una vez (SR-09). Interruptor `email` apagado → `cancelled` con `last_error = channel_disabled`.
- Rebotes: `DeliveryStatusPoller` consulta `deliveryStatus` de cada correo enviado a los 30 min y a las 24 h [SUPUESTO] y guarda `delivery_status`.
- Baja: `UnsubscribeTokens` (ADR-0020); el POST inserta en `email_unsubscribe_token_use` con `ON CONFLICT DO NOTHING` y hace *upsert* de `email_kind_preference(enabled = false, source = one_click)`; audita `notification.email_unsubscribed` (sin token).

Parte diario (`reporting/internal/daily/**`): manejador de `TaskType.DAILY_OPS_REPORT` (global, 06:00 Lima [SUPUESTO]) → por espacio activo, hechos con los servicios de consulta → `ReportNarrator.narrate(DAILY_OPS, …)` si el interruptor efectivo lo permite (caché por espacio y fecha) → se conservan solo los párrafos con `unverifiedCount = 0` → `daily_ops_report` → al terminar todos, `DailyOpsReportsReady`. Destinatarios: `operator` activos por sus espacios asignados y `admin` activos por todos; un correo por persona.

### 2.3 Datos y migraciones

**`db/migration/identity/V202611281010__identity_f4.sql`** (con `feature_switch` de SPEC-019): `favorite_space (app_user_id uuid FK app_user ON DELETE CASCADE, space_id uuid FK space ON DELETE CASCADE, position smallint NOT NULL CHECK (BETWEEN 1 AND 6), created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY (app_user_id, space_id), UNIQUE (app_user_id, position))`; índice `(space_id)`. El tope de 6 se valida en el servicio (`setMyFavoriteSpaces` reemplaza el conjunto en una transacción).

**`db/migration/notification/V202611281020__notification_f4.sql`**
- `notice` (ALTER): `ADD audience_kind text NULL CHECK IN ('space_users','reservation_range')`, `ADD audience_from timestamptz NULL`, `ADD audience_to timestamptz NULL`, `ADD send_email boolean NOT NULL DEFAULT false`, `ADD origin text NOT NULL DEFAULT 'manual' CHECK IN ('manual','closure','task')`, `ADD message_template_id uuid NULL FK message_template ON DELETE SET NULL`, `ADD variables jsonb NULL`; `CHECK (audience_kind <> 'reservation_range' OR (audience_from IS NOT NULL AND audience_to > audience_from))`; `CHECK (NOT send_email OR audience_kind IS NOT NULL)`; *backfill* `origin = 'closure'` donde `closure_id IS NOT NULL`. Índice `(space_id, status, expires_at)`.
- `message_template`: `message_template_id uuid PK`, `space_id uuid NOT NULL FK space ON DELETE CASCADE`, `name text NOT NULL CHECK (char_length BETWEEN 1 AND 80)`, `kind text NOT NULL CHECK IN ('info','closure','maintenance','event')`, `title_template text NOT NULL CHECK (char_length <= 160)`, `body_template text NOT NULL CHECK (char_length <= 2400)`, `variables text[] NOT NULL`, `created_by uuid NOT NULL FK app_user`, `created_at`, `updated_at timestamptz NOT NULL`; `UNIQUE (space_id, lower(name))` (índice único).
- `notice_recipient`: `notice_id uuid FK notice ON DELETE CASCADE`, `app_user_id uuid FK app_user ON DELETE CASCADE`, `reason text NOT NULL CHECK IN ('favorite','recent_reservation','assigned_operator','reservation_in_range')`, `email_planned boolean NOT NULL`, `created_at`; PK `(notice_id, app_user_id)`; índice `(app_user_id)`.
- `notification` (ALTER): ampliar `CHECK source_kind` con `'reminder','daily_ops','reservation_event'`; `ADD email_kind text NULL CHECK IN ('alert_critical','alert','reservation','notice','report','daily_ops','reminder')`; `ADD priority smallint NULL CHECK (BETWEEN 1 AND 7)`; `ADD provider_message_id text NULL`; `ADD delivery_status text NULL CHECK IN ('pending','delivered','bounced','complained','unknown')`; `ADD delivery_checked_at timestamptz NULL`; `CHECK (channel <> 'email' OR email_kind IS NOT NULL)` como `NOT VALID` y validado tras *backfill* (`email_kind` desde `source_kind`/`stage`: alerta con severidad alta → `alert_critical`, alerta → `alert`, `report`/`bulletin` → `report`, `notice`/`closure` → `notice`, `reservation` → `reservation`, `system` → `alert`; `priority` por la tabla de R11). Índice parcial `(priority, next_attempt_at) WHERE state IN ('pending','pending_budget')`.
Desvío: `ck_notification_email_kind_required` no se crea en la migración (pruebas existentes insertan canal `email` sin `email_kind`); la exigencia se valida en la aplicación (DPR-037).
- `email_kind_preference`: `app_user_id uuid FK app_user ON DELETE CASCADE`, `kind text CHECK IN (los 7 tipos)`, `enabled boolean NOT NULL`, `source text NOT NULL CHECK IN ('preferences','one_click')`, `updated_at timestamptz NOT NULL`; PK `(app_user_id, kind)`; `CHECK (kind <> 'alert_critical' OR enabled)`. Sin fila = activo.
- `email_unsubscribe_token_use`: `token_hash text PK CHECK (token_hash ~ '^[0-9a-f]{64}$')`, `app_user_id uuid NULL FK app_user ON DELETE SET NULL`, `kind text NOT NULL`, `kid text NOT NULL`, `used_at timestamptz NOT NULL DEFAULT now()`; purga a los 180 días [SUPUESTO].
- `reservation_reminder`: `reservation_id uuid PK FK reservation ON DELETE CASCADE`, `app_user_id uuid NOT NULL FK app_user ON DELETE CASCADE`, `space_id uuid NOT NULL FK space`, `starts_at timestamptz NOT NULL`, `due_at timestamptz NULL`, `state text NOT NULL CHECK IN ('scheduled','sent','skipped_late','skipped_cancelled','skipped_quiet_hours','skipped_disabled','skipped_budget')`, `notification_id uuid NULL FK notification ON DELETE SET NULL`, `created_at`, `decided_at timestamptz NULL`; `CHECK (state <> 'scheduled' OR due_at IS NOT NULL)`; índice parcial `(due_at) WHERE state = 'scheduled'`. La FK a `reservation` cruza esquema de módulo solo como integridad referencial (patrón ya usado por `notification.recipient_id`); el código no lee tablas de `booking`.

**`db/migration/reporting/V202611281030__reporting_f4.sql`** (con `report_summary` de SPEC-020): `daily_ops_report (daily_ops_report_id uuid PK, space_id uuid NOT NULL FK space, report_date date NOT NULL, status text NOT NULL CHECK IN ('ready','partial'), sections jsonb NOT NULL, content_hash text NOT NULL CHECK (~ '^[0-9a-f]{64}$'), narrative jsonb NULL, narrative_status text NOT NULL CHECK IN ('ok','ai_disabled','ai_unavailable','budget_exhausted','omitted'), model text NULL, prompt_version text NULL, generated_at timestamptz NOT NULL DEFAULT now(), UNIQUE (space_id, report_date))`; purga a los 90 días [SUPUESTO].

### 2.4 Eventos y auditoría
Consume: `booking.ReservationConfirmed`, `ReservationCancelled`, `ReservationChanged`; `reporting.DailyOpsReportsReady`; `assistant.AiSpendThresholdReached`. Publica (reporting): `DailyOpsReportsReady`. Auditoría: `notice.published` (con `recipient_count`), `message_template.created|updated|deleted`, `notification.email_unsubscribed`, `notification.email_kinds_changed`.

### 2.5 Seguridad por rol y espacio
- Avisos, plantillas y vista previa: `operator` asignado o `admin`; visible fuera de ámbito → 403; invisible → 404 (DLT-037). La vista previa solo da conteos.
- `/me/*`: solo datos propios. Favoritos solo de espacios visibles.
- Baja: token firmado, efecto limitado a un tipo de una persona; nunca un `GET` con efecto; el token no aparece en registros.
- Datos de usuarios escapados en HTML y texto; sin identificadores internos en correos.

## 3. Tareas (LOTE-F4-04)

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Favoritos e inicio `/` | R1, R2 | `FavoriteSpacesApiTest`; Vitest y E2E del inicio |
| T2 | Avisos con audiencia, `notice_recipient`, vencimiento y `/me/notices` | R3–R5 | `NoticeAudienceTest` (tres usuarios), `NoticeExpiryTest` (CP-35 local) |
| T3 | Plantillas con variables cerradas | R6 | `TemplateVariablesTest` |
| T4 | Estadísticas por aviso y rebotes | R7 | `DeliveryStatsTest`, `DeliveryStatusPollerTest` |
| T5 | Compositor, plantillas HTML y texto, cabeceras por tipo | R8, R9, R13, R17 | `EmailComposerTest` (cabeceras por tipo, sin UUID, texto equivalente, escape) |
| T6 | Eventos de `booking` y correos de reserva | R9 | `ReservationEmailIdempotencyTest` |
| T7 | Recordatorios | R10 | `ReminderPlannerTest` (24 h, 2 h, silencio, tarde, presupuesto) |
| T8 | Prioridades, presupuesto, `Idempotency-Key` y relectura de clave | R11, R18 | `EmailPriorityTest`, `ResendKeyRefreshTest` |
| T9 | Preferencias por tipo y baja en un clic | R12–R14 | `UnsubscribeTokenTest`, `OneClickUnsubscribeApiTest` (sin *cookies*, dos veces) |
| T10 | Parte diario | R15, R16 | `DailyOpsReportTest` (sin IA; párrafo inventado descartado) |

## 4. Verificación
- **Comandos.** `python -X utf8 contracts/harness/run.py`; `node --experimental-strip-types --test tools/acceptance/contracts/*.spec.ts`; `./mvnw -B -ntp verify`; `npm run lint && npm test && npm run e2e`.
- **Resultado esperado.** Todo verde; arnés sin hallazgos con el esquema `unsubscribe_token`.
- **Plan de QA de invariantes.** INV-10: con el interruptor `email` apagado o el proveedor caído, cada aviso y alerta queda en la plataforma; INV-05: matriz de avisos, plantillas y vista previa por rol y espacio (DLT-037); INV-09: parte diario sin IA; DLT-015: silencio y alta severidad; D-17: presupuesto con prioridades y `skipped_budget` de recordatorios.
- **Filas de evidencia previstas.** EV de CP-35 en `prod`, de un correo de cada tipo recibido con cabeceras inspeccionadas (MEDIDO en el cliente), de la baja en un clic real y del parte diario.
- **Capturas previstas.** FIG del inicio `/` (390 px y 1280 px), de `/ops/comms` con estadísticas, y de cada correo en claro y oscuro.

## 5. Antecedente en el prototipo
Consultado `.dev/referencias/mvp/` (SPEC-016 y lecciones de correo). El prototipo enviaba texto plano sin preferencias por tipo ni baja. Se toma la cola con presupuesto de F3; se corrige con plantillas HTML y texto, tipos, prioridades, baja en un clic firmada y recordatorios. Del `frontend/` del MVP se importan las tarjetas del inicio y el editor de avisos si existen en `feat/panel-moderno`, adaptados y registrados en `.dev/policy/frontend_importados.csv`.

## 6. Riesgos
- Presupuesto de 80 correos/día con varios espacios: el parte se agrupa por persona y los recordatorios se omiten sobre el 80 %.
- SPF, DKIM y DMARC del dominio remitente [NO VERIFICADO]: sin ellos, la baja en un clic de algunos proveedores no se ofrece.
- Rebotes solo por consulta: `email_bounced = null` si el proveedor no informa.
- `ReservationChanged` no tiene publicador hasta que exista una operación de cambio de reserva.
- Valores [SUPUESTO]: 180 días de «usuarios del espacio», 06:00 del parte, adelanto en silencio, consultas de rebote a 30 min y 24 h, 10 bajas por minuto por IP, purgas de 90 y 180 días.
