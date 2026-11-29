# SPEC-026 · Comunicación: boletín, aprobación de envíos masivos, encuestas, Telegram y datos abiertos

| Campo | Valor |
|---|---|
| **Fase** | F5 (LOTE-F5-03; contratos cerrados en LOTE-F5-01) |
| **Estado** | aprobada (contratos cerrados) |
| **FE** | FE-31 · FE-34 · FE-38 · FE-37 · FE-90 |
| **RF** | — (las FE citadas son la fuente) |
| **RNF** | RNF-20 (correlación en cada `Problem`) |
| **D** | D-16 (tareas programadas), D-17 (puerto de notificación; Telegram canal opcional para operadores), D-25 |
| **INV** | INV-05 (ámbito por espacio); privacidad de respuestas y de datos abiertos (02 §1.2) |
| **PV/CP** | — (escenarios protegidos de FE-34 y FE-90 en LOTE-F5-03) |
| **SD** | SD-15 (WhatsApp fuera; Telegram como FE-37) |
| **Deltas activos** | DLT-006 (sin SUS), DLT-015 (silencio 22:00–07:00, presupuesto, reglas de destinatarios), DLT-017, DLT-026 (encuestas en `notification`), DLT-028, DLT-037, DLT-044 (propuesto) |
| **Fuentes leídas íntegras** | 02 §1.2, §3.2, §5.6, NE-06; 03 D-16, D-17, SD-15, AA-09; DELTAS citados; `spazia-api` 1.15.0; `public-api` 1.1.1; migraciones `notification` vigentes |

Marcas: [SUPUESTO] lleva valor por defecto; no quedan aclaraciones pendientes. Decisión de Telegram en ADR-0027. **FE-90 (datos abiertos): manda SPEC-030 (R17–R19, contratos y datos) con ADR-0029**; aquí solo se enlaza para que la FE conste en la línea de comunicación, sin duplicar contratos.

## 1. Requisitos

**Historias por rol.**
- Como `operator`, quiero programar un boletín de mis espacios, encuestar brevemente a sus usuarios y recibir mis alertas por Telegram si lo vinculo.
- Como `admin`, quiero aprobar todo envío masivo antes de que salga y publicar datos abiertos agregados sin datos personales.
- Como `user`, quiero responder una encuesta sin que se sepa qué respondí y recibir solo lo que me afecta.

**Requisitos (EARS).**

FE-34 · Aprobación de envíos masivos
- **R1.** Cuando se publica un aviso (FE-28, ya existente) o vence la emisión de un boletín y la audiencia real calculada supera 200 destinatarios, el sistema debe dejarlo `pending_approval`, crear una `send_approval` y no encolar ninguna `notification`.
- **R2.** Cuando la audiencia real es ≤ 200, el sistema debe enviarlo sin aprobación.
- **R3.** Cuando un `admin` aprueba, el sistema debe recalcular la audiencia (respetando bajas y preferencias), encolar una sola vez y registrar la decisión en auditoría; cuando rechaza, el aviso vuelve a `draft` con el motivo y la emisión del boletín queda `rejected`.
- **R4.** Cuando una aprobación sigue pendiente 72 h [SUPUESTO], el sistema debe marcarla `expired` y no enviar.
- **R5.** Cuando un rol distinto de `admin` intenta aprobar o rechazar, el sistema debe responder 403.

FE-31 · Boletín periódico
- **R6.** Cuando llega la ventana de la tarea programada `newsletter` de un boletín activo, el sistema debe crear una emisión única por `(newsletter_id, scheduled_for)` y enviarla por el puerto de notificación respetando el silencio nocturno, el presupuesto diario de correo y las reglas de destinatarios (DLT-015), pasando por R1.
- **R7.** Cuando el boletín está cancelado, el sistema no debe emitir.
- **R8.** Cuando la tarea se reintenta para la misma ventana, el sistema no debe duplicar la emisión (enviado una vez).

FE-38 · Encuestas breves (sin SUS, DLT-006)
- **R9.** Cuando un `operator` (sus espacios) o un `admin` crea una encuesta, el sistema debe aceptar de 1 a 5 preguntas [SUPUESTO] de tipo `single_choice` (2–6 opciones) o `scale` (1–5).
- **R10.** Cuando un `user` con el espacio visible responde una encuesta abierta, el sistema debe guardar la respuesta sin identidad ni marca de tiempo y, por separado, la participación; un segundo intento responde 409 `already_answered`.
- **R11.** Cuando se piden resultados, el sistema debe devolver solo agregados por pregunta; si hay menos de 5 respuestas [SUPUESTO k = 5], solo el total.
- **R12.** Ningún camino de datos ni de API debe unir una `survey_response` con un usuario.

FE-37 · Telegram opcional (D-17, SD-15)
- **R13.** Cuando un `operator` pide un código de vínculo, el sistema debe emitir un código de un uso con vencimiento de 10 min [SUPUESTO], guardar solo su *hash* y mostrar el enlace al bot.
- **R14.** Cuando el sondeo programado `telegram_poll` recibe `/start <código>` válido y vigente, el sistema debe vincular ese chat al operador, consumir el código y confirmar en el chat sin datos personales.
- **R15.** Cuando hay una alerta de un espacio del operador vinculado, el sistema debe enviarle por Telegram un único mensaje por episodio con el título de la alerta, el nombre del espacio y un enlace; nunca nombres, correos ni teléfonos.
- **R16.** Cuando el operador no está vinculado, desvincula, o el interruptor `telegram` está apagado, el sistema no debe enviar por Telegram.
- **R17.** El *token* del bot solo se lee de SSM (`/tesis-spazia/prod/telegram/token`, AA-09) y nunca aparece en registros ni respuestas.

FE-90 · Datos abiertos
- **R18.** Cuando un `admin` publica un conjunto de datos abiertos, el sistema debe cumplir SPEC-030 R17 (granularidad `hour` o `day`, nunca menor a 1 h; k ≥ 5, por omisión 5 [SUPUESTO, ADR-0029]).
- **R19.** Cuando alguien descarga un conjunto publicado, el sistema debe cumplir SPEC-030 R18–R19 (solo agregados, sin datos personales, celdas pequeñas suprimidas); uno retirado responde 404.

**Criterios de aceptación (dado/cuando/entonces).**
- **R1.** Dado un aviso con audiencia real 201, cuando se publica, entonces queda `pending_approval`, existe una `send_approval` `pending` y no hay filas en `notification` con su `source_id`.
- **R2.** Dado un aviso con audiencia real 200, cuando se publica, entonces se encola sin aprobación.
- **R3.** Dada una aprobación pendiente, cuando un `admin` aprueba dos veces, entonces se encola una sola vez y hay una fila de auditoría; cuando rechaza, el aviso vuelve a `draft`.
- **R4.** Dado el reloj fijo a 72 h de la solicitud, cuando corre la limpieza, entonces la aprobación queda `expired` y nada se envía.
- **R5.** Dado un `operator`, cuando llama a `approveSend`, entonces 403.
- **R6–R8.** Dado un boletín semanal de lunes 09:00, cuando la tarea corre dos veces en la misma ventana, entonces existe una sola `newsletter_issue` `sent`.
- **R7.** Dado un boletín cancelado, cuando llega su hora, entonces no hay emisión.
- **R9.** Dada una encuesta con 6 preguntas, cuando se crea, entonces 400 `survey_too_long`.
- **R10.** Dado un usuario que respondió, cuando responde de nuevo, entonces 409 `already_answered` y el número de respuestas no cambia.
- **R11.** Dadas 4 respuestas, cuando se piden resultados, entonces solo `response_count = 4` y `suppressed = true`.
- **R12.** Dado el esquema de `notification`, cuando se inspecciona `survey_response`, entonces no tiene columnas de usuario ni de tiempo, y la prueba de arquitectura confirma que ningún repositorio une ambas tablas.
- **R13–R14.** Dado un código emitido, cuando llega `/start` con él, entonces el chat queda vinculado; con el mismo código otra vez, o vencido, no vincula.
- **R15.** Dadas dos alarmas del mismo episodio, cuando se notifican, entonces sale un mensaje por Telegram, sin nombre, correo ni teléfono (doble de `TelegramChannel`).
- **R16.** Dado un operador desvinculado, cuando hay alerta, entonces no hay llamada al doble de `TelegramChannel`.
- **R17.** Dado el registro de la aplicación tras un sondeo, cuando se busca el *token*, entonces no aparece (prueba de patrones de secretos).
- **R18.** Dado un conjunto con una hora de 3 observaciones de ocupación, cuando se descarga, entonces esa celda sale nula con `suppressed = true` y ninguna fila tiene granularidad < 1 h (criterio detallado en SPEC-030).
- **R19.** Dado un conjunto retirado, cuando un cliente lo descarga, entonces 404.

**Fuera de alcance.** WhatsApp (SD-15); encuestas SUS (DLT-006); Telegram para `user` y `admin` (FE-37 es solo O); boletines por SMS.

## 2. Diseño

### 2.1 Contratos (cerrados)

`spazia-api` sube de **1.15.0 a 1.16.0** (subida única de LOTE-F5-01); `public-api` 1.2.0 lo define SPEC-030 (FE-90 y SensorThings); esta SPEC no le añade operaciones. Convenciones, ámbito (DLT-037) y límites (DLT-028) como en SPEC-025 §2.1. `switch_key` añade `telegram`.

| operationId | Método y ruta | Roles · ámbito | Éxito | 400 | 401 | 403 | 404 | 409 | 429 |
|---|---|---|---|---|---|---|---|---|---|
| listNewsletters | GET `/api/v1/spaces/{space_id}/newsletters` | operator · asignado; admin · todos | 200 página `Newsletter` | sí | sí | sí | sí | — | sí |
| createNewsletter | POST `/api/v1/spaces/{space_id}/newsletters` | operator · asignado; admin · todos | 201 `Newsletter` | sí | sí | sí | sí | — | sí |
| getNewsletter | GET `/api/v1/spaces/{space_id}/newsletters/{newsletter_id}` | operator · asignado; admin · todos | 200 | — | sí | sí | sí | — | sí |
| updateNewsletter | PATCH `/api/v1/spaces/{space_id}/newsletters/{newsletter_id}` | operator · asignado; admin · todos | 200 | sí | sí | sí | sí | `version_conflict`, `newsletter_cancelled` | sí |
| cancelNewsletter | POST `/api/v1/spaces/{space_id}/newsletters/{newsletter_id}/cancel` | operator · asignado; admin · todos | 200 | — | sí | sí | sí | `newsletter_cancelled` | sí |
| listNewsletterIssues | GET `/api/v1/spaces/{space_id}/newsletters/{newsletter_id}/issues` | operator · asignado; admin · todos | 200 página `NewsletterIssue` | sí | sí | sí | sí | — | sí |
| listSendApprovals | GET `/api/v1/send-approvals?status` | admin · todos | 200 página `SendApproval` | sí | sí | sí | — | — | sí |
| approveSend | POST `/api/v1/send-approvals/{approval_id}/approve` | admin · todos | 200 `SendApproval` | — | sí | sí | sí | `approval_not_pending` | sí |
| rejectSend | POST `/api/v1/send-approvals/{approval_id}/reject` | admin · todos | 200 `SendApproval` | sí (`reason` obligatorio) | sí | sí | sí | `approval_not_pending` | sí |
| listSpaceSurveys | GET `/api/v1/spaces/{space_id}/surveys` | user · visible (solo `open`); operator · asignado; admin · todos | 200 página `Survey` | sí | sí | sí | sí | — | sí |
| createSurvey | POST `/api/v1/spaces/{space_id}/surveys` | operator · asignado; admin · todos | 201 `Survey` | sí (`survey_too_long`, `survey_question_invalid`) | sí | sí | sí | — | sí |
| getSurvey | GET `/api/v1/spaces/{space_id}/surveys/{survey_id}` | user · visible (si `open`; con `answered`); operator · asignado; admin | 200 | — | sí | sí | sí | — | sí |
| updateSurvey | PATCH `/api/v1/spaces/{space_id}/surveys/{survey_id}` | operator · asignado; admin · todos | 200 | sí | sí | sí | sí | `survey_not_draft`, `version_conflict` | sí |
| publishSurvey | POST `/api/v1/spaces/{space_id}/surveys/{survey_id}/publish` | operator · asignado; admin · todos | 200 | — | sí | sí | sí | `survey_not_draft` | sí |
| closeSurvey | POST `/api/v1/spaces/{space_id}/surveys/{survey_id}/close` | operator · asignado; admin · todos | 200 | — | sí | sí | sí | `survey_not_open` | sí |
| submitSurveyResponse | POST `/api/v1/spaces/{space_id}/surveys/{survey_id}/responses` | user · visible | 204 | sí (`answer_invalid`) | sí | sí | sí | `already_answered`, `survey_not_open` | sí |
| getSurveyResults | GET `/api/v1/spaces/{space_id}/surveys/{survey_id}/results` | operator · asignado; admin · todos | 200 `SurveyResults` | — | sí | sí | sí | — | sí |
| getMyTelegramLink | GET `/api/v1/me/telegram-link` | operator · propio | 200 `TelegramLink` | — | sí | sí | — | — | sí |
| createTelegramLinkCode | POST `/api/v1/me/telegram-link/code` | operator · propio | 201 `TelegramLinkCode` | — | sí | sí | — | `telegram_unavailable` | sí (5/h) |
| deleteMyTelegramLink | DELETE `/api/v1/me/telegram-link` | operator · propio | 204 | — | sí | sí | sí (sin vínculo) | — | sí |

**Operaciones nuevas: 20 en `spazia-api`** (las de FE-90 están en SPEC-030). Cambian sin romper: `Notice.status` añade `pending_approval`; `createNotice`/`updateNotice` devuelven el aviso con ese estado cuando aplica R1; `ScheduledTask.kind` añade `newsletter` (espacio) y `telegram_poll` (global); `switch_key` añade `telegram`.

**Esquemas nuevos** (`snake_case`, `additionalProperties: false`):
- `Newsletter` {`newsletter_id` ro, `space_id` ro, `title` 1–120, `body` 1–4000 (texto plano con enlaces), `audience`: `NoticeAudience` (vigente), `schedule` {`frequency` ∈ {`weekly`, `monthly`}, `weekday` 1–7 (si `weekly`), `day_of_month` 1–28 (si `monthly`), `time` `HH:MM`}, `include_latest_bulletin` booleano (enlaza el último boletín PDF de FE-73 si existe), `status` ∈ {`active`, `cancelled`} ro, `next_run_at` ro, `version` ro}.
- `NewsletterIssue` {`issue_id`, `scheduled_for`, `status` ∈ {`pending_approval`, `sending`, `sent`, `rejected`, `expired`, `cancelled`}, `audience_count`, `delivery`: `DeliveryStats` (vigente)}.
- `SendApproval` {`approval_id` ro, `subject_kind` ∈ {`notice`, `newsletter_issue`}, `subject_id`, `space_id`, `title`, `audience_count`, `requested_by_display` ro, `requested_at`, `status` ∈ {`pending`, `approved`, `rejected`, `expired`}, `decided_at`, `reason`}.
- `Survey` {`survey_id` ro, `space_id` ro, `title` 1–120, `questions` 1–5 [`SurveyQuestion`], `status` ∈ {`draft`, `open`, `closed`} ro, `opens_at` ro, `closes_at` opcional, `answered` booleano ro (solo para `user`), `version` ro}.
- `SurveyQuestion` {`question_id` ro, `kind` ∈ {`single_choice`, `scale`}, `prompt` 1–200, `options` 2–6 textos (solo `single_choice`)}.
- `SurveyResponseSubmit` {`answers`: [{`question_id`, `option_index` o `scale_value` 1–5}]}, todas las preguntas obligatorias.
- `SurveyResults` {`response_count`, `suppressed` booleano, `questions`: [{`question_id`, `counts`: [entero] o `null`, `mean` o `null` (solo `scale`)}]}.
- `TelegramLink` {`linked` booleano, `linked_at` o `null`, `channel_enabled` booleano}. Nunca expone el identificador del chat.
- `TelegramLinkCode` {`deep_link` (URI `https://t.me/<bot>?start=<código>`), `code` (10 caracteres base32 de Crockford), `expires_at`}; se muestra una sola vez.

### 2.2 Módulos y puertos

- `notification` (dueño de boletines, aprobaciones, encuestas y Telegram; DLT-026). Implementa `assistant.api.NoticeDrafts` (puerto invertido que define SPEC-028; `notice.origin` suma `assistant` allí): todo borrador así creado también pasa por R1 al publicarse. Puerto propio: `notification.api.TelegramChannel` (implementación de `NotificationChannel` para el canal `telegram`; su doble en pruebas). Manejadores `newsletter` y `telegram_poll` registrados en `scheduling`.
- El tipo `bulletin` vigente sigue siendo el boletín PDF de `reporting` (FE-73); FE-31 usa el tipo nuevo `newsletter` para no compartir manejador (un manejador por tipo).
- `reporting` e `integration`: datos abiertos según SPEC-030 (`reporting.api.OpenData`); sin cambios desde esta SPEC.
- Eventos: `SendApprovalRequested(approvalId, subjectKind, audienceCount)` → aviso en plataforma a los `admin`; `SendApprovalDecided(approvalId, status)`; `SurveyPublished(surveyId, spaceId)` → aviso a usuarios del espacio por las reglas de destinatarios (DLT-015).
- Vencimiento de aprobaciones (R4): barrido programado `ApprovalService.sweep` de `notification` (`@Scheduled`, cada `spazia.notification.approval-sweep-ms`, por omisión 5 min [SUPUESTO]); no añade un tipo a `ScheduledTask`. Además, la bandeja vence lo cumplido antes de listarse y `approveSend` responde 409 `approval_not_pending` a una solicitud ya vencida.

### 2.3 Datos y migraciones

`notification` (una migración nueva):

| Tabla | Columnas (tipo, restricción) |
|---|---|
| `notice` (ALTER) | `ck_notice_status` añade `'pending_approval'`; `rejection_reason text NULL` |
| `notification` (ALTER) | `ck_notification_channel` añade `'telegram'`; `source_kind` añade `'newsletter'`, `'send_approval'`, `'survey'` y los de SPEC-025 |
| `newsletter` | `newsletter_id uuid PK`, `space_id uuid NOT NULL FK space`, `title text NOT NULL CHECK (char_length BETWEEN 1 AND 120)`, `body text NOT NULL CHECK (char_length BETWEEN 1 AND 4000)`, `audience jsonb NOT NULL`, `scheduled_task_id uuid NOT NULL UNIQUE`, `include_latest_bulletin boolean NOT NULL DEFAULT false`, `status text NOT NULL CHECK (IN ('active','cancelled'))`, `created_by uuid NOT NULL`, `version integer NOT NULL DEFAULT 0` |
| `newsletter_issue` | `issue_id uuid PK`, `newsletter_id uuid NOT NULL FK`, `scheduled_for timestamptz NOT NULL`, `task_run_id uuid NULL`, `status text NOT NULL CHECK (IN ('pending_approval','sending','sent','rejected','expired','cancelled'))`, `audience_count integer NOT NULL CHECK (>= 0)`, `sent_at timestamptz NULL`; **`uq_newsletter_issue_window UNIQUE (newsletter_id, scheduled_for)`** |
| `send_approval` | `approval_id uuid PK`, `subject_kind text NOT NULL CHECK (IN ('notice','newsletter_issue'))`, `subject_id uuid NOT NULL`, `space_id uuid NOT NULL`, `audience_count integer NOT NULL CHECK (audience_count > 200)`, `requested_by uuid NOT NULL`, `requested_at timestamptz NOT NULL`, `status text NOT NULL CHECK (IN ('pending','approved','rejected','expired'))`, `decided_by uuid NULL`, `decided_at timestamptz NULL`, `reason text NULL`, `CHECK ((status = 'pending') = (decided_at IS NULL))`; único parcial `(subject_kind, subject_id) WHERE status = 'pending'` |
| `survey` | `survey_id uuid PK`, `space_id uuid NOT NULL FK space`, `title text NOT NULL`, `status text NOT NULL CHECK (IN ('draft','open','closed'))`, `opens_at`, `closes_at timestamptz NULL`, `created_by uuid NOT NULL`, `version integer NOT NULL DEFAULT 0` |
| `survey_question` | `question_id uuid PK`, `survey_id uuid NOT NULL FK`, `position smallint NOT NULL CHECK (BETWEEN 1 AND 5)`, `kind text NOT NULL CHECK (IN ('single_choice','scale'))`, `prompt text NOT NULL`, `options text[] NULL`, `CHECK ((kind = 'single_choice') = (options IS NOT NULL AND cardinality(options) BETWEEN 2 AND 6))`; `UNIQUE (survey_id, position)` |
| `survey_response` | **anónima**: `response_id uuid PK` (aleatorio v4, nunca ordenable por tiempo), `survey_id uuid NOT NULL FK`, `answers jsonb NOT NULL`; **sin columnas de usuario, sesión, IP ni tiempo** |
| `survey_participation` | PK `(survey_id, app_user_id)`; sin columnas de tiempo ni referencia a `survey_response`. Se inserta en la misma transacción que la respuesta; la PK rechaza la segunda (409) |
| `telegram_link` | `app_user_id uuid PK FK app_user`, `chat_id bigint NOT NULL UNIQUE`, `linked_at timestamptz NOT NULL`; se borra al desvincular y al suprimir la cuenta (ARCO) |
| `telegram_link_code` | `code_hash bytea PK` (SHA-256), `app_user_id uuid NOT NULL`, `expires_at timestamptz NOT NULL`, `consumed_at timestamptz NULL`; a lo sumo un código vigente por usuario (único parcial `(app_user_id) WHERE consumed_at IS NULL`), purga a las 24 h |
| `telegram_poll_state` | fila única `id smallint PK CHECK (id = 1)`, `last_update_id bigint NOT NULL`, `polled_at timestamptz NOT NULL` |

`reporting`: `open_dataset` y `open_dataset_space` los define SPEC-030; esta SPEC no migra `reporting`.

### 2.4 Seguridad por rol y espacio

Matriz de 02 §3.2: «Avisos, boletín…» O en sus espacios, U lectura. Aprobaciones solo `admin` (un `admin` autor aprueba su propio envío con confirmación explícita y queda en auditoría [SUPUESTO]). Telegram solo `operator`; su canal entrega solo alertas de espacios asignados. El *token* del bot se lee de SSM al iniciar, con caché en memoria; nunca se registra. La prueba de patrones de secretos cubre el formato del *token*.

### 2.5 Observabilidad

Métricas: `notification.approval{status}`, `notification.newsletter.issues{status}`, `notification.telegram.sent{result}`, `notification.telegram.poll{result}`. Alarma si `telegram_poll` falla 6 ventanas seguidas [SUPUESTO].

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Aprobación de envíos (avisos y emisiones) | R1–R5 | 200 sale, 201 no encola; doble aprobación → un envío |
| T2 | Boletín y su tarea `newsletter` | R6–R8 | reloj fijo, dos ejecuciones → una emisión |
| T3 | Encuestas anónimas | R9–R12 | prueba de esquema y de arquitectura; 409 en la segunda |
| T4 | Telegram: código, sondeo, canal | R13–R17 | doble de `TelegramChannel`; código reutilizado no vincula |
| T5 | Datos abiertos: se implementan según SPEC-030 | R18–R19 | la de SPEC-030 (descarga con celdas suprimidas) |

## 4. Verificación

- **Comandos.** `./mvnw -B -ntp verify`; `python -X utf8 scripts/ci/validate_contracts.py`; `python -X utf8 scripts/ci/test_secret_patterns.py`; escenarios de `tools/acceptance/comms/` por el `qa`.
- **Plan de QA por invariante.** INV-05: encuestas, boletines y aprobaciones con dos espacios (403/404 de DLT-037). Privacidad: R12 (esquema y arquitectura) y R18 (`CHECK (k_min >= 5)` de SPEC-030). Telegram: R15 y R17.
- **Filas de evidencia previstas.** FE-34 (200/201), FE-31 (envío único), FE-38 (anonimato), FE-37 (humo real con el bot en LOTE-F5-08, depende de AA-09), FE-90 (supresión).
- **Capturas previstas.** Bandeja de aprobaciones (A), editor y resultados de encuesta (O), respuesta (U, 390 px), vínculo de Telegram (O), publicación de datos abiertos (A); claro y oscuro.

## 5. Antecedente en el prototipo

Sin antecedente de boletín, encuestas, Telegram ni datos abiertos. La web reutiliza los componentes de avisos de F4 y las primitivas importadas en LOTE-F5-01 (filas en `.dev/policy/frontend_importados.csv`).

## 6. Riesgos

- Reidentificación por pocas respuestas o celdas pequeñas (media · alto): k = 5 [SUPUESTO] en encuestas y datos abiertos; sin tiempos en la respuesta.
- Telegram no disponible o *token* ausente (media · bajo): el canal es opcional; `createTelegramLinkCode` responde 409 `telegram_unavailable`; las alertas siguen por plataforma y correo.
- Salida a internet del núcleo hacia la API del bot [NO VERIFICADO]: se comprueba en LOTE-F5-08; ADR-0027 §6.
- Aprobaciones olvidadas (media · medio): aviso a `admin` al solicitar y vencimiento a 72 h.
