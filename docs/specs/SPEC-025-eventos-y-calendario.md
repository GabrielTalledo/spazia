# SPEC-025 · Eventos con cupo, reservas recurrentes, lista de espera, liberación por ausencia y calendario

| Campo | Valor |
|---|---|
| **Fase** | F5 (LOTE-F5-02; contratos cerrados en LOTE-F5-01) |
| **Estado** | aprobada (contratos cerrados) |
| **FE** | FE-10 · FE-07 · FE-05 · FE-06 · FE-13 · FE-11 · FE-04 (revalidación) |
| **RF** | RF-10 |
| **RNF** | RNF-20 (correlación en cada `Problem`) |
| **D** | D-16 (tareas programadas con `SKIP LOCKED`), D-17 (puerto de notificación), D-25 (idioma por capa) |
| **INV** | INV-04 (exclusión de franjas), INV-05 (ámbito por espacio), INV-03 (sin medición no se infiere) |
| **PV/CP** | CP-07 · CP-34 |
| **SD** | SD-18 (calendario) |
| **Deltas activos** | DLT-015, DLT-017, DLT-028, DLT-037, DLT-044 (propuesto), CFL-026 |
| **Fuentes leídas íntegras** | 02 §1.2 (RS-08), §3.2 (matriz de roles), §5.5, §6 (IND-18); 03 D-16, D-17, INV-04, INV-05; DELTAS DLT-015, 017, 028, 037, 044; contrato `spazia-api` 1.15.0; migración `booking` vigente |

Marcas: [SUPUESTO] lleva valor por defecto; no quedan aclaraciones pendientes.

## 1. Requisitos

**Historias por rol.**
- Como `user`, quiero inscribirme en un evento con cupo, reservar una franja semanal, esperar una franja ocupada y exportar mis reservas a mi calendario, para planificar mi actividad sin llamar a nadie.
- Como `operator`, quiero fijar el cupo de los eventos de mis espacios, ver inscritos y asistencia medida, y que las franjas no usadas vuelvan a la oferta sin castigar a nadie.
- Como `admin`, quiero lo mismo sobre todos los espacios.

**Requisitos (EARS).**

FE-10 · Eventos con cupo
- **R1.** Cuando un usuario se inscribe en un evento con `capacity` definido y `registered_count + held_count < capacity`, el sistema debe registrar la inscripción e incrementar el contador en la misma sentencia atómica.
- **R2.** Cuando el cupo está lleno, el sistema debe rechazar la inscripción con 409 `event_full` y ofrecer unirse a la lista de espera; el aforo nunca se excede, ni con solicitudes simultáneas.
- **R3.** Cuando el usuario ya tiene una inscripción vigente en el evento, el sistema debe responder 409 `already_registered`.
- **R4.** Cuando el usuario cancela su inscripción antes del inicio, el sistema debe marcarla `cancelled`, liberar el cupo y ofrecerlo a la lista de espera del evento (R13).

FE-07 · Reservas recurrentes (RF-10)
- **R5.** Cuando un usuario crea una serie semanal, el sistema debe evaluar cada ocurrencia con la política de reserva y la restricción de exclusión, crear las que pasan y devolver en la misma respuesta la lista de creadas y la de conflictos con su motivo.
- **R6.** Cuando una ocurrencia cae fuera de la ventana de anticipación de la política, el sistema debe dejarla `pending` y materializarla con la tarea diaria `reservation_series` al entrar en la ventana; si entonces choca, debe marcarla `conflict` y avisar al titular una vez (D-17).
- **R7.** Cuando el titular cancela la serie, el sistema debe cancelar solo las ocurrencias futuras que aún admiten cancelación por la política; las pasadas y las que ya pasaron el plazo de cancelación se conservan y se informan.

FE-05 · Lista de espera
- **R8.** Cuando un usuario intenta una franja o un evento lleno, el sistema debe permitirle unirse a la lista de espera de esa franja o evento, en orden de llegada.
- **R9.** Cuando una franja o un cupo se libera (cancelación, liberación por ausencia o baja de inscripción), el sistema debe ofrecerlo al primero en espera con vencimiento `offer_expires_at = min(now + waitlist_offer_minutes, inicio)` y avisarle (D-17).
- **R10.** Cuando una oferta vence sin aceptación, el sistema debe marcarla `expired` y ofrecer al siguiente en espera.
- **R11.** Mientras una oferta está vigente, el sistema debe rechazar con 409 `waitlist_offer_pending` las reservas de terceros que se superpongan con la franja ofrecida.
- **R12.** Cuando el usuario acepta una oferta vigente, el sistema debe crear la reserva por la vía normal (política y exclusión, INV-04); dos aceptaciones simultáneas producen una sola reserva.
- **R13.** Cuando se acepta una oferta de evento, el sistema debe convertir el cupo retenido en inscripción sin exceder `capacity`.

FE-06 · Liberación por ausencia (RS-08)
- **R14.** Cuando pasan `no_show_release_minutes` desde el inicio de una reserva `confirmed` y (a) la política exige *check-in* y no lo hay, o (b) la ocupación medida es casi nula [SUPUESTO: mediana < 1 persona con ≥ 2 capturas válidas en el margen; CFL-026], el sistema debe pasarla a `released` con `release_reason = no_show`, liberar la franja y aplicar R9.
- **R15.** Cuando no hay medición válida y la política no exige *check-in*, el sistema no debe liberar (INV-03).
- **R16.** Cuando libera una reserva, el sistema no debe registrar sanción, ni contarla para `max_active` ni `max_per_day_per_user`, y debe avisar al titular con un texto sin culpa.

FE-13 · Sugerencia de reprogramación
- **R17.** Cuando el titular pide sugerencias para su reserva, el sistema debe devolver hasta 3 franjas libres del mismo espacio, dentro de la política, con severidad pronosticada menor que la de la reserva (puerto `ExpectedConditionSource`), y nunca cambiar la reserva por sí solo.
- **R18.** Cuando no hay pronóstico disponible, el sistema debe responder 200 con lista vacía y `reason = no_forecast`.

FE-11 · iCalendar (SD-18)
- **R19.** Cuando un usuario exporta sus reservas, el sistema debe devolver un `text/calendar` válido RFC 5545, con `VTIMEZONE` `America/Lima`, `UID` estable `<reservation_id>@spazia` y solo sus propias reservas.
- **R20.** Cuando un rol con el espacio visible exporta los eventos del espacio, el sistema debe incluir solo eventos públicos y cierres, sin datos de personas.

Calendario e IND-18
- **R21.** Cuando un rol pide el calendario de un espacio visible en un rango ≤ 62 días, el sistema debe devolver franjas de reservas, cierres y eventos; las reservas ajenas aparecen como `busy`, sin titular.
- **R22.** Cuando el `operator` del espacio o el `admin` pide la asistencia de un evento terminado, el sistema debe devolver inscritos, ocupación medida (máximo de capturas válidas en la ventana del evento [SUPUESTO]), el cociente y `n`; sin capturas, `status = no_measurement` y valores nulos, nunca cero.

FE-04 · Recordatorios (revalidación de CP-34)
- **R23.** Cuando se crea una reserva desde una serie o desde una oferta aceptada, el sistema debe programar su recordatorio exactamente como en una reserva normal: uno por ocurrencia, enviado una vez.

**Criterios de aceptación (dado/cuando/entonces).**
- **R1–R2.** Dado un evento con `capacity = 10` y 9 inscritos, cuando llegan 20 inscripciones simultáneas, entonces exactamente 1 se acepta, 19 reciben 409 `event_full` y `registered_count = 10` (20 repeticiones, 0 excesos).
- **R3.** Dado un usuario inscrito, cuando repite la inscripción, entonces 409 `already_registered` y el contador no cambia.
- **R4.** Dado un evento lleno con uno en espera, cuando un inscrito cancela, entonces el primero en espera recibe oferta y `held_count = 1`.
- **R5.** Dada una serie de 6 ocurrencias con la 3.ª superpuesta a un cierre, cuando se crea, entonces 201 con 5 creadas, 1 conflicto `slot_taken` y ninguna franja superpuesta.
- **R6.** Dada una ocurrencia `pending` que al entrar en la ventana choca con otra reserva, cuando corre `reservation_series`, entonces queda `conflict` y sale un único aviso.
- **R7.** Dada una serie con 2 ocurrencias pasadas y 4 futuras, una dentro del plazo de cancelación, cuando se cancela, entonces 3 pasan a `cancelled` y la respuesta informa 1 conservada.
- **R8.** Dada una franja ocupada, cuando el usuario se une a la espera, entonces queda `waiting` con su posición; si la franja está libre, 409 `slot_available`.
- **R9–R10.** Dado el reloj fijo y dos en espera, cuando se cancela la reserva, entonces el primero recibe oferta; cuando pasan `waitlist_offer_minutes`, entonces su entrada queda `expired` y el segundo recibe oferta.
- **R11.** Dada una oferta vigente, cuando un tercero intenta reservar la franja, entonces 409 `waitlist_offer_pending`.
- **R12.** Dada una oferta vigente, cuando llegan dos aceptaciones simultáneas del titular, entonces existe una sola reserva y ambas respuestas la devuelven (idempotencia).
- **R13.** Dado un evento con oferta de cupo, cuando se acepta, entonces `held_count` baja en 1, `registered_count` sube en 1 y nunca supera `capacity`.
- **R14.** Dada una política con *check-in* obligatorio y margen 15 min, cuando pasan 15 min sin *check-in*, entonces la reserva queda `released` (`no_show`) y se emite `ReservationReleased`.
- **R15.** Dado un espacio sin capturas válidas y sin *check-in* obligatorio, cuando corre `no_show_release`, entonces la reserva sigue `confirmed`.
- **R16.** Dada una reserva liberada, cuando el usuario reserva de nuevo, entonces sus cuotas no reflejan la liberada y no existe fila de sanción; el aviso no contiene «penalidad», «incumplimiento» ni equivalentes.
- **R17.** Dada una reserva con severidad pronosticada 3, cuando pide sugerencias, entonces cada propuesta tiene severidad < 3, está libre y dentro de la política, y la reserva queda idéntica (mismo `version`).
- **R18.** Dado que no hay pronóstico, cuando pide sugerencias, entonces 200, `items = []`, `reason = no_forecast`.
- **R19.** Dadas reservas de dos usuarios, cuando uno exporta, entonces el archivo pasa un analizador RFC 5545 y no contiene `UID` ni texto del otro.
- **R20.** Dado un evento privado y uno público, cuando se exportan los eventos del espacio, entonces solo aparece el público y los cierres.
- **R21.** Dado un rango de 63 días, cuando se pide el calendario, entonces 400 `range_too_long`; con un espacio fuera de ámbito pero visible, 403; invisible, 404 (DLT-037).
- **R22.** Dado un evento sin capturas, cuando se pide la asistencia, entonces `status = no_measurement`, `measured_occupancy = null`, `ratio = null`.
- **R23.** Dada una serie de 3 ocurrencias creadas, cuando se acercan sus horas, entonces sale un recordatorio por ocurrencia y ninguno duplicado (CP-34).

**Fuera de alcance.** Pagos o depósitos; sanciones (RS-08 las prohíbe); suscripción por URL al calendario (solo descarga con sesión [SUPUESTO]); series no semanales; reprogramación automática.

## 2. Diseño

### 2.1 Contratos (cerrados)

`contracts/openapi/spazia-api.openapi.yaml` sube de **1.15.0 a 1.16.0** (una sola subida menor para todo LOTE-F5-01, compartida con SPEC-026 a SPEC-030). Convenciones vigentes: `x-roles`, `Problem` RFC 9457 con `code`, paginación por cursor `{items, next_cursor}`, `TooManyRequests` con `Retry-After`. Ámbito (DLT-037): espacio visible pero fuera del ámbito del rol → 403; espacio invisible o hijo de otro espacio → 404. El ámbito se escribe en la `description` de cada operación y se aplica en el servidor. Límites (DLT-028): escrituras 30/min por usuario; reservas, series, aceptaciones e inscripciones 10/min.

Leyenda de ámbito: **propio** = solo recursos del llamante; **visible** = espacios visibles para el rol; **asignado** = espacios del `operator`; **todos** = `admin`.

| operationId | Método y ruta | Roles · ámbito | Éxito | 400 | 401 | 403 | 404 | 409 | 429 |
|---|---|---|---|---|---|---|---|---|---|
| createEventRegistration | POST `/api/v1/spaces/{space_id}/events/{event_id}/registrations` | user, operator, admin · visible, para sí | 201 `EventRegistration` | sí | sí | sí | sí | `event_full`, `already_registered`, `registration_closed`, `event_started` | sí |
| listEventRegistrations | GET `/api/v1/spaces/{space_id}/events/{event_id}/registrations` | operator · asignado; admin · todos | 200 página `EventRegistration` | sí | sí | sí | sí | — | sí |
| cancelEventRegistration | POST `/api/v1/spaces/{space_id}/events/{event_id}/registrations/{registration_id}/cancel` | user, operator, admin · propio | 200 `EventRegistration` | — | sí | sí | sí | `event_started`, `already_cancelled` | sí |
| listMyEventRegistrations | GET `/api/v1/me/event-registrations` | user, operator, admin · propio | 200 página | sí | sí | — | — | — | sí |
| getEventAttendance | GET `/api/v1/spaces/{space_id}/events/{event_id}/attendance` | operator · asignado; admin · todos | 200 `EventAttendance` | — | sí | sí | sí | `event_not_finished` | sí |
| joinWaitlist | POST `/api/v1/spaces/{space_id}/waitlist` | user, operator, admin · visible, para sí | 201 `WaitlistEntry` | sí | sí | sí | sí | `slot_available`, `seats_available`, `already_waiting`, `waitlist_disabled`, `slot_started` | sí |
| listSpaceWaitlist | GET `/api/v1/spaces/{space_id}/waitlist` | operator · asignado; admin · todos | 200 página `WaitlistEntry` | sí | sí | sí | sí | — | sí |
| listMyWaitlistEntries | GET `/api/v1/me/waitlist` | user, operator, admin · propio | 200 página | sí | sí | — | — | — | sí |
| acceptWaitlistOffer | POST `/api/v1/spaces/{space_id}/waitlist/{waitlist_entry_id}/accept` | user, operator, admin · propio | 200 `WaitlistEntry` (con `reservation_id` o `event_registration_id`) | — | sí | sí | sí | `waitlist_offer_expired`, `waitlist_not_offered`, códigos de política (`policy_max_active`, `policy_max_daily`, …) | sí |
| leaveWaitlist | POST `/api/v1/spaces/{space_id}/waitlist/{waitlist_entry_id}/leave` | user, operator, admin · propio | 200 `WaitlistEntry` | — | sí | sí | sí | `waitlist_closed` | sí |
| createReservationSeries | POST `/api/v1/spaces/{space_id}/reservation-series` | roles de `createReservation` · visible, para sí | 201 `ReservationSeriesResult` | sí (`series_too_long`, `series_rule_invalid`) | sí | sí | sí | `series_no_occurrence` (ninguna creable ni pendiente) | sí |
| getReservationSeries | GET `/api/v1/spaces/{space_id}/reservation-series/{series_id}` | titular · propio; operator · asignado; admin · todos | 200 `ReservationSeries` | — | sí | sí | sí | — | sí |
| cancelReservationSeries | POST `/api/v1/spaces/{space_id}/reservation-series/{series_id}/cancel` | titular · propio | 200 `ReservationSeriesCancelResult` | — | sí | sí | sí | `series_not_active` | sí |
| listMyReservationSeries | GET `/api/v1/me/reservation-series` | roles de `createReservation` · propio | 200 página | sí | sí | — | — | — | sí |
| listRescheduleSuggestions | GET `/api/v1/spaces/{space_id}/reservations/{reservation_id}/reschedule-suggestions` | titular · propio | 200 `RescheduleSuggestions` | — | sí | sí | sí | `reservation_not_active` | sí |
| exportMyReservationsIcs | GET `/api/v1/me/reservations.ics` | user, operator, admin · propio | 200 `text/calendar` | — | sí | — | — | — | sí |
| exportSpaceEventsIcs | GET `/api/v1/spaces/{space_id}/events.ics` | user, operator, admin · visible | 200 `text/calendar` | — | sí | sí | sí | — | sí |
| getSpaceCalendar | GET `/api/v1/spaces/{space_id}/calendar?from&to` | user, operator, admin · visible | 200 `SpaceCalendar` | sí (`range_too_long`, `range_invalid`) | sí | sí | sí | — | sí |

**Operaciones nuevas: 18.** Cambian sin romper: `SpaceEvent` (crear y editar eventos), `Reservation`, `BookingPolicy` y `createReservation` (nuevo 409 `waitlist_offer_pending`). `cancelReservation` gana un cuerpo opcional `{reason}` (≤ 200) definido en SPEC-028; aquí solo se referencia, y su cancelación dispara R9.

**Esquemas nuevos o ampliados** (`snake_case`, `additionalProperties: false`):
- `SpaceEvent` + `capacity` (entero 1–10000, `null` = sin cupo), `registration_open` (booleano, por defecto `true`), `registered_count` y `seats_left` (solo lectura; `seats_left = capacity − registered_count − held_count`, `null` sin cupo).
- `EventRegistration` {`registration_id` uuid ro, `event_id` uuid ro, `status` ∈ {`registered`, `cancelled`} ro, `registered_at` ro, `cancelled_at` ro, `display_name` ro (solo en `listEventRegistrations`)}. El cuerpo de alta es vacío `{}`.
- `EventAttendance` {`event_id`, `registered_count`, `measured_occupancy` entero o `null`, `ratio` número o `null`, `n_captures` entero, `status` ∈ {`measured`, `no_measurement`}}.
- `WaitlistJoin` (`oneOf`): {`event_id` uuid} o {`starts_at`, `ends_at` date-time}.
- `WaitlistEntry` {`waitlist_entry_id` ro, `space_id` ro, `event_id` o `starts_at`/`ends_at`, `status` ∈ {`waiting`, `offered`, `accepted`, `expired`, `left`} ro, `position` entero ro (solo `waiting`), `offered_at` ro, `offer_expires_at` ro, `reservation_id` ro, `event_registration_id` ro, `created_at` ro}.
- `ReservationSeriesCreate` {`by_weekday` arreglo único de 1–7 (ISO, 1 = lunes), 1–7 elementos; `interval_weeks` 1–4; `start_time` `HH:MM` hora local; `duration_minutes` entero; `first_date`, `until_date` date; `party_size` si la política lo usa}. Reglas: `until_date − first_date ≤ 182 días` y ≤ 26 ocurrencias [SUPUESTO]; zona fija `America/Lima`.
- `ReservationSeries` {`series_id` ro, regla anterior, `status` ∈ {`active`, `cancelled`, `finished`} ro, `occurrences`: [`SeriesOccurrence`]}.
- `SeriesOccurrence` {`occurs_on` date, `starts_at`, `ends_at`, `status` ∈ {`pending`, `created`, `conflict`, `cancelled`}, `reservation_id` o `null`, `conflict_code` (código de `Problem`) o `null`}.
- `ReservationSeriesResult` {`series`: `ReservationSeries`, `created`: [`SeriesOccurrence`], `conflicts`: [`SeriesOccurrence`], `pending`: [`SeriesOccurrence`]}.
- `ReservationSeriesCancelResult` {`cancelled`: [`SeriesOccurrence`], `kept`: [{`occurrence`, `reason` ∈ {`past`, `cancel_deadline_passed`}}]}.
- `RescheduleSuggestions` {`items`: hasta 3 {`starts_at`, `ends_at`, `expected_severity` 0–4}, `current_severity` o `null`, `reason` ∈ {`ok`, `no_forecast`, `no_better_slot`}}.
- `SpaceCalendar` {`from`, `to`, `items`: [{`kind` ∈ {`reservation`, `closure`, `event`}, `starts_at`, `ends_at`, `title` (cierres y eventos), `mine` booleano, `busy` booleano, `reservation_id` solo si `mine`, `event_id` solo eventos}]}.
- `Reservation` + `series_id` (uuid o `null`), `released_at`, `release_reason` ∈ {`no_show`} o `null` (todo solo lectura).
- `BookingPolicy` + `check_in_required` (booleano, por defecto `false`), `waitlist_offer_minutes` (5–1440, por defecto 30 [SUPUESTO]).
- `ScheduledTask.kind` + `waitlist_offers`, `no_show_release`, `reservation_series` (los tres globales).

### 2.2 Módulos y puertos

- `booking` (dueño). Dependencias permitidas: añade `scheduling` (registro de manejadores) y `occupancy :: query` (`OccupancyQuery`, para R14 y R22). Sin ciclos: `occupancy` no depende de `booking`.
- Puerto publicado en `booking.api` (como `booking.api.query` vigente y SPEC-028): `booking.api.EventCapacity` {`Optional<Seats> seats(UUID spaceId, UUID eventId)`} con `Seats(capacity, registered, held)`; consulta de solo lectura para tablero y asistente.
- Eventos de dominio (paquete raíz `booking`, como `ReservationCancelled` vigente; publicados por el *outbox* de Spring Modulith): `WaitlistOfferIssued(waitlistEntryId, spaceId, appUserId, offerExpiresAt, kind)`, `ReservationReleased(reservationId, spaceId, appUserId, reason)`, `ReservationSeriesOccurrenceConflicted(seriesId, occursOn, appUserId, code)`, `EventRegistrationChanged(eventId, registrationId, spaceId, bookingEventId, userId, change, eventTitle, eventStartsAt, occurredAt)`, donde `eventId` identifica la publicación (clave de deduplicación), `bookingEventId` el evento del espacio y `change` ∈ {`REGISTERED`, `CANCELLED`, `PROMOTED_FROM_WAITLIST`}. `eventTitle` y `eventStartsAt` son aditivos (DPR-094 b) para nombrar el evento en el aviso sin leer tablas de `booking`; las publicaciones guardadas antes en `event_publication` llegan sin ellos y el aviso dice «el evento». La firma de los otros tres eventos se toma del código de `booking`. `notification` los consume (D-17): `notification.source_kind` añade `waitlist_offer`, `reservation_released`, `series_conflict`, `event_registration`. El silencio nocturno y el presupuesto (DLT-015) aplican a todos salvo a `waitlist_offer`, que se entrega en plataforma siempre y por correo respetando el silencio [SUPUESTO].
- Manejadores `ScheduledTaskHandler`: `waitlist_offers` (cada minuto: vence ofertas y emite la siguiente), `no_show_release` (cada 5 min [SUPUESTO]), `reservation_series` (diaria 03:00 Lima). Todos con `FOR UPDATE SKIP LOCKED` (D-16) y una fila por ventana en `task_run`.
- Tras confirmar una cancelación o liberación, un *listener* `AFTER_COMMIT` dentro de `booking` intenta la oferta inmediata; la tarea `waitlist_offers` es la red de seguridad.

### 2.3 Datos y migraciones (`booking`, una migración nueva)

| Tabla | Columnas (tipo, restricción) |
|---|---|
| `event` (ALTER) | `capacity integer NULL CHECK (capacity BETWEEN 1 AND 10000)`, `registration_open boolean NOT NULL DEFAULT true`, `registered_count integer NOT NULL DEFAULT 0 CHECK (registered_count >= 0)`, `held_count integer NOT NULL DEFAULT 0 CHECK (held_count >= 0)`, `ck_event_capacity CHECK (capacity IS NULL OR registered_count + held_count <= capacity)` |
| `event_registration` | `registration_id uuid PK`, `event_id uuid NOT NULL FK event`, `space_id uuid NOT NULL`, `app_user_id uuid NOT NULL`, `status text NOT NULL CHECK (status IN ('registered','cancelled'))`, `registered_at timestamptz NOT NULL`, `cancelled_at timestamptz NULL`; **`uq_event_registration_active UNIQUE (event_id, app_user_id) WHERE status = 'registered'`** (índice único parcial) |
| `reservation_series` | `series_id uuid PK`, `space_id uuid NOT NULL`, `app_user_id uuid NOT NULL`, `by_weekday smallint[] NOT NULL CHECK (cardinality BETWEEN 1 AND 7 y valores 1–7)`, `interval_weeks smallint NOT NULL CHECK (BETWEEN 1 AND 4)`, `start_time time NOT NULL`, `duration_minutes integer NOT NULL CHECK (> 0)`, `first_date date NOT NULL`, `until_date date NOT NULL CHECK (until_date >= first_date AND until_date - first_date <= 182)`, `timezone text NOT NULL DEFAULT 'America/Lima'`, `party_size integer NULL`, `status text NOT NULL CHECK (IN ('active','cancelled','finished'))`, `created_at`, `cancelled_at` |
| `reservation_series_occurrence` | PK `(series_id, occurs_on date)`, `starts_at timestamptz NOT NULL`, `ends_at timestamptz NOT NULL`, `status text NOT NULL CHECK (IN ('pending','created','conflict','cancelled'))`, `reservation_id uuid NULL UNIQUE FK reservation`, `conflict_code text NULL`; `CHECK ((status = 'created') = (reservation_id IS NOT NULL))`; índice `(status, starts_at) WHERE status = 'pending'` |
| `reservation` (ALTER) | `series_id uuid NULL FK reservation_series`, `released_at timestamptz NULL`, `release_reason text NULL CHECK (release_reason IN ('no_show'))`, `CHECK ((status = 'released') = (released_at IS NOT NULL))` |
| `booking_policy` (ALTER) | `check_in_required boolean NOT NULL DEFAULT false`, `waitlist_offer_minutes integer NOT NULL DEFAULT 30 CHECK (BETWEEN 5 AND 1440)` |
| `waitlist_entry` | `waitlist_entry_id uuid PK`, `space_id uuid NOT NULL`, `app_user_id uuid NOT NULL`, `event_id uuid NULL FK event`, `slot tstzrange NULL`, `CHECK ((event_id IS NULL) <> (slot IS NULL))`, `status text NOT NULL CHECK (status IN ('waiting','offered','accepted','expired','left'))`, `created_at timestamptz NOT NULL`, `offered_at`, `offer_expires_at timestamptz NULL`, `CHECK ((status = 'offered') = (offer_expires_at IS NOT NULL AND offered_at IS NOT NULL))`, `reservation_id uuid NULL FK reservation`, `event_registration_id uuid NULL FK event_registration`; únicos parciales: `(app_user_id, event_id) WHERE status IN ('waiting','offered')`, `(app_user_id, space_id, slot) WHERE status IN ('waiting','offered')`; en eventos puede haber tantas ofertas simultáneas como cupos liberados, acotadas por `held_count` y `ck_event_capacity`; **una oferta por franja: `EXCLUDE USING gist (space_id WITH =, slot WITH &&) WHERE (status = 'offered')`**; índice FIFO `(space_id, created_at) WHERE status = 'waiting'` |

Reglas de concurrencia:
- Inscripción: `UPDATE event SET registered_count = registered_count + 1 WHERE event_id = ? AND registration_open AND (capacity IS NULL OR registered_count + held_count < capacity) RETURNING …`; 0 filas → 409 `event_full`. El `CHECK ck_event_capacity` es la segunda barrera.
- Oferta de evento: `held_count + 1` con la misma condición; aceptar mueve 1 de `held_count` a `registered_count`; vencer o salir resta 1 de `held_count`.
- Aceptar oferta de franja: `SELECT … FOR UPDATE` de la entrada; si ya está `accepted`, devuelve la misma reserva (idempotente). La reserva pasa por la política y por `ex_calendar_slot_overlap` (INV-04). Si la política la rechaza, la oferta sigue vigente hasta vencer.
- `createReservation` de un tercero consulta ofertas `offered` superpuestas en la misma transacción → 409 `waitlist_offer_pending`.
- La reserva `released` libera su `calendar_slot` (`status = 'released'`), que deja de participar en la exclusión.

### 2.4 Seguridad por rol y espacio

Autorización en el servidor con el ámbito de DLT-037 y la matriz de 02 §3.2: inscritos con nombre visible solo para `operator` del espacio y `admin` («Ver reservas de otros con datos personales»: O de sus espacios). El calendario y el iCalendar nunca incluyen datos de otras personas (INV-05). Las cuentas desactivadas no aparecen en listas de espera.

### 2.5 Observabilidad

Métricas: `booking.event.registrations{result}`, `booking.waitlist.offers{result=accepted|expired}`, `booking.noshow.released`, `booking.series.conflicts`. Registros con `correlation_id`; nunca datos personales en registros.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Migración y entidades de cupo e inscripción | R1–R4 | Testcontainers: 20 hilos × 20 repeticiones, 0 excesos |
| T2 | Series y materialización diaria | R5–R7, R23 | serie con 1 conflicto; cancelación con conservadas; recordatorio por ocurrencia |
| T3 | Lista de espera, ofertas y vencimiento | R8–R13 | reloj fijo; dos aceptaciones simultáneas → una reserva |
| T4 | Liberación por ausencia | R14–R16 | con y sin *check-in*; sin medición no libera; sin sanción |
| T5 | Sugerencias | R17–R18 | reserva sin cambios; severidad menor |
| T6 | iCalendar | R19–R20 | analizador RFC 5545 (ical4j en prueba); sin datos ajenos |
| T7 | Calendario y asistencia | R21–R22 | rango 63 días → 400; sin capturas → `no_measurement` |

## 4. Verificación

- **Comandos.** `./mvnw -B -ntp verify` (pruebas de módulo y `ApplicationModules.verify()`); `python -X utf8 scripts/ci/validate_contracts.py`; escenarios protegidos de `tools/acceptance/booking/` por el `qa`.
- **Resultado esperado.** Todo en verde; 0 excesos de cupo (MEDIDO en 20 repeticiones); 0 franjas superpuestas.
- **Plan de QA por invariante.** INV-04: prueba concurrente de aceptación de oferta y de series contra `ex_calendar_slot_overlap`. INV-05: exportación y calendario con dos usuarios y dos espacios (403/404 de DLT-037). INV-03: R15.
- **Filas de evidencia previstas.** EV de concurrencia de cupo (FE-10), de series (FE-07), de ofertas (FE-05), de liberación (FE-06), de iCalendar (FE-11) y de recordatorios (FE-04, CP-34).
- **Capturas previstas.** Calendario mes y semana (U, 1280 px y 390 px, claro y oscuro); inscripción con cupo lleno y oferta vigente (U); serie con conflictos (U); inscritos y asistencia (O).

## 5. Antecedente en el prototipo

El prototipo tenía reservas simples sin cupo ni series. Se importan del `frontend/` del MVP los componentes de calendario que lista LOTE-F5-02 tarea 9 (con sus filas en `.dev/policy/frontend_importados.csv`). Nada del *backend* se copia.

## 6. Riesgos

- Condiciones de carrera en cupo y ofertas (alta · alto): sentencia atómica + `CHECK` + exclusión; pruebas concurrentes.
- Umbral de «ocupación casi nula» (media · medio): [SUPUESTO] mediana < 1 con ≥ 2 capturas; CFL-026 fija que manda la definición del indicador; se ajusta solo por `procesos/cambio.md`.
- Ofertas que vencen de noche sin aviso por correo (media · bajo): siempre llegan en plataforma; el vencimiento nunca pasa del inicio.
- Ocurrencias que chocan al materializarse (media · bajo): aviso único por ocurrencia.
