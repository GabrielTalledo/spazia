# Módulo `booking`

**Estado.** Implementado en LOTE-F2-06 (política, disponibilidad, reservas, cierres y mantenimientos, límite diario por persona). En F3 los avisos de cierre los entrega `notification` (consume `ClosureScheduled`) y se añade el índice `ix_reservation_space_start (space_id, starts_at)` (`V202611271400`, LOTE-F3-03) para las estadísticas y la exportación de reservas. En F5 (LOTE-F5-02, SPEC-025) suma eventos con cupo e inscripción, series semanales, lista de espera con oferta, liberación por ausencia, sugerencias de reprogramación, calendario del espacio e iCalendar (ver «F5»).

## 1. Responsabilidad
Política de reservas, calendario, reservas, cierres, mantenimientos y eventos. Fuente: 06 §3. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública (paquete raíz): eventos `ClosureScheduled`, `ReservationConfirmed`, `ReservationCancelled` y `ReservationChanged`; puertos `ExpectedCondition`/`ExpectedConditionSource` y `ReservationLookup`; e interfaz con nombre `booking :: query` (`BookingQuery`, F4). La implementación está en `booking/internal/`. Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `shared :: web`, `space`, `audit`, `scheduling` y `occupancy` con `occupancy :: query` (estas dos desde F5, DPR-083). La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`booking_policy`, `calendar_slot`, `reservation`, `closure` y `event` (`V1_07`); F3 añade `ix_reservation_space_start` (`V202611271400`); F5 añade `event_registration`, `reservation_series`, `reservation_series_occurrence` y `waitlist_entry` (`V202611291000`) y el endurecimiento de la liberación (`V202611292021`); F5-07 añade `booking_disabled_space` (`V202611300100`).

## 4. Eventos
Publica `ClosureScheduled` (F2) y, desde F4, `ReservationConfirmed` y `ReservationCancelled` (ver «F4»); desde F5, `WaitlistOfferIssued`, `ReservationReleased`, `ReservationSeriesOccurrenceConflicted` y `EventRegistrationChanged`; no consume eventos. Relaciones: `docs/architecture/c4-components.md`.

## 5. Invariantes que protege
Protege la ausencia de solapes de reserva y que un cierre notifique por evento y no por llamada directa.

## 6. Pruebas
`ReservationRulesTest`, `ReservationApiTest`, `ClosureAvailabilityApiTest`, `BookingReservationLookupTest` (F4) y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); 06 §3. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## 4. F2 · Política, disponibilidad, reservas y cierres
**Qué hace.** `CalendarController` y `AvailabilityService` calculan la disponibilidad por franja; `ReservationController` y `ReservationService` crean y cancelan reservas; `ClosureService` programa cierres y mantenimientos y libera las reservas afectadas. `ReservationRules` valida sin base (FE-02, FE-08): intervalo, cupo, duración, alineación a la franja, anticipación y horario, cada rechazo con motivo estable del contrato. `Policy` es la política vigente del espacio.
**Límite diario.** La migración `V202611261020__booking_daily_limit.sql` agrega `booking_policy.max_per_day_per_user` (por defecto 1, `CHECK > 0`). La cifra no la fija el maestro: es un [SUPUESTO] de diseño que el operador edita.
**Eventos.** Publica `ClosureScheduled` (con las reservas liberadas, para avisar una sola vez por reserva en F3) dentro de la transacción del cierre; expone `ExpectedCondition` y `ExpectedConditionSource`.
**Invariantes.** Sin solapes por la exclusión de la base (traducida a 409); X-03 y AP-10 revisados sin cambio.

## Preguntas de defensa
1. **¿Cómo se impide la doble reserva concurrente?** Con la restricción de exclusión de la base, no con una comprobación previa; ambos errores (23P01, 40P01) se traducen a 409.
2. **¿Por qué el máximo por día es 1?** Valor inicial conservador y editable; es un supuesto declarado, no un requisito del maestro.
3. **¿Qué ocurre con las reservas al programar un cierre?** Se liberan en la misma transacción y el evento las lista.

## F4 · Eventos de reserva, consultas y audiencias (LOTE-F4-01, LOTE-F4-02 y LOTE-F4-04; SPEC-021 §2.2)
- **Eventos.** [`ReservationService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/internal/ReservationService.java) publica `ReservationConfirmed` al crear y `ReservationCancelled` (`USER` u `OPERATOR`) al cancelar; [`ClosureService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/internal/ClosureService.java), uno `CLOSURE` por reserva liberada, además de `ClosureScheduled`. Cada evento lleva un `eventId` propio que `notification` usa como clave de deduplicación para el correo y el recordatorio de la reserva. `ReservationChanged` está declarado pero ninguna operación lo publica todavía.
- **`ReservationLookup`** (`ReservationLookupService`): titulares que se cruzan con un intervalo, titulares recientes del espacio (audiencia de avisos, FE-29), titulares de las reservas liberadas y la reserva que un recordatorio vuelve a comprobar antes de salir. Así `notification` no lee la tabla `reservation`.
- **`BookingQuery`** (`booking :: query`): disponibilidad por franja, reservas propias, eventos (solo públicos para `user`) y cierres, para las herramientas del asistente (T-03, T-04, T-07). La autorización la aplica quien llama.

Pregunta de defensa: **¿por qué la cancelación por cierre publica un evento por reserva si ya existe `ClosureScheduled`?** Porque cada consumidor necesita un hecho distinto: el aviso de cierre sale una vez por `ClosureScheduled`, y `ReservationCancelled` con `CLOSURE` solo anula el recordatorio pendiente de esa reserva.

## F5 · Eventos con cupo, series, lista de espera, liberación por ausencia y calendario (LOTE-F5-02; SPEC-025)

**Qué resuelve.** Que una persona se inscriba en un evento sin exceder el aforo, reserve una franja semanal, espere una franja o un cupo ocupados y exporte su calendario; que el operador vea inscritos y asistencia medida, y que las franjas no usadas vuelvan a la oferta sin castigar a nadie (RS-08). Fuentes: 02 §5.5 y §6 (IND-18), 03 D-16, D-17 e INV-04, SD-18, DLT-017, DLT-028 y DLT-044.

### F5.1 · Piezas y rutas
| Subpaquete de `booking/internal/` | Clases | Rutas (`/api/v1`, contrato 1.16.0) | FE |
|---|---|---|---|
| `events/` | `EventController`, `EventService`, `EventSeats`, `EventStore`, `AttendanceService` | `POST /spaces/{space_id}/events/{event_id}/registrations`, `GET` de la misma ruta, `POST …/registrations/{registration_id}/cancel`, `GET /me/event-registrations`, `GET …/events/{event_id}/attendance` | FE-10, IND-18 |
| `series/` | `SeriesController`, `SeriesService`, `SeriesRule`, `SeriesStore`, `SeriesMaterializationHandler` | `POST /spaces/{space_id}/reservation-series`, `GET …/{series_id}`, `POST …/{series_id}/cancel`, `GET /me/reservation-series` | FE-07, RF-10 |
| `waitlist/` | `WaitlistController`, `WaitlistService`, `WaitlistOffers`, `WaitlistStore`, `WaitlistTriggers` | `POST /spaces/{space_id}/waitlist`, `GET` de la misma ruta, `GET /me/waitlist`, `POST …/waitlist/{waitlist_entry_id}/accept` y `…/leave` | FE-05 |
| `noshow/` | `NoShowRelease` (manejador de `no_show_release`) | — (tarea programada) | FE-06, RS-08 |
| `suggest/` | `SuggestionController`, `SuggestionService` | `GET /spaces/{space_id}/reservations/{reservation_id}/reschedule-suggestions` | FE-13 |
| `ical/` | `ICalendar`, `ICalendarController` | `GET /me/reservations.ics`, `GET /spaces/{space_id}/events.ics` | FE-11, SD-18 |
| raíz de `internal/` | `SpaceCalendarController`, `BookingRateLimit`, `OccupancyCaptures` | `GET /spaces/{space_id}/calendar?from&to` (≤ 62 días) | SD-18 |

La tabla ubica cada funcionalidad en un subpaquete propio; todos comparten la política (`ReservationRules`) y la inserción de `ReservationService`. Web: `frontend/src/features/events/` (calendario mes, semana y día, ficha y formulario de evento, inscritos) y `frontend/src/features/bookings/` (series, lista de espera con su oferta y vencimiento, sugerencias, aviso de conflicto).

### F5.2 · Cómo fluye cada caso
- **Inscripción con cupo (FE-10, R1 a R4).** Una sola sentencia atómica suma la inscripción solo si `registered_count + held_count < capacity`; si no afecta filas, responde 409 `event_full`. La restricción `ck_event_capacity` es la segunda barrera. Al cancelar antes del inicio, el cupo se libera y se ofrece a la espera del evento.
- **Series semanales (FE-07, R5 a R7).** Cada ocurrencia pasa por la misma política y la misma inserción que una reserva suelta, de modo que la exclusión de la base (INV-04) decide los choques. La respuesta separa creadas, conflictos con su motivo y pendientes. Las que están fuera de la ventana de anticipación quedan `pending` y las materializa la tarea diaria `reservation_series`. Cancelar la serie anula solo las futuras que aún admiten cancelación y declara las conservadas (`past` o `cancel_deadline_passed`).
- **Lista de espera con oferta (FE-05, R8 a R13).** La espera sigue el orden de llegada. Al liberarse una franja o un cupo, `WaitlistOffers` ofrece al primero con vencimiento `min(ahora + waitlist_offer_minutes, inicio)`; si la franja ya empezó y fue liberada por ausencia, el tope es el fin (DPR-084). Una oferta vencida pasa al siguiente. Mientras la oferta está vigente, `ex_waitlist_entry_offer` impide otra oferta solapada y las reservas de terceros reciben 409 `waitlist_offer_pending`. Aceptar crea la reserva por la vía normal y es idempotente: dos aceptaciones simultáneas producen una sola reserva. En un evento, aceptar mueve una unidad de `held_count` a `registered_count`.
- **Liberación por ausencia (FE-06, R14 a R16).** La tarea `no_show_release` toma las reservas `confirmed` sin *check-in* (índice `ix_reservation_no_show`). Libera si la política exige *check-in* y no lo hubo, o si la ocupación medida es casi nula (mediana menor que 1 persona con al menos 2 capturas válidas [SUPUESTO], CFL-026). Sin medición válida y sin *check-in* obligatorio no libera (INV-03). La reserva pasa a `released` con `released_at` y `release_reason = no_show`, sin sanción ni efecto en cuotas, y la franja se ofrece a la espera.
- **Margen de la liberación (DPR-091 b).** El margen `no_show_release_minutes` corre desde **max(inicio, creación)**. Una reserva creada con la franja ya empezada (una oferta aceptada, DPR-084) recibe su propio margen y no se libera en el instante en que nace. Ejemplo con margen de 15 min: una reserva normal se libera a inicio + 16 min; una creada a inicio + 10 min sigue `confirmed` a inicio + 16 y se libera al cumplir creación + 15.
- **Sugerencias (FE-13, R17 y R18).** Hasta 3 franjas libres del mismo espacio con severidad pronosticada menor (puerto `ExpectedConditionSource`). Nunca modifican la reserva. Sin pronóstico, la respuesta es una lista vacía con `reason = no_forecast`.
- **Calendario e iCalendar (FE-11, SD-18, R19 a R21).** El calendario del espacio muestra las reservas ajenas como `busy`, sin titular. La exportación usa RFC 5545 con `VTIMEZONE` `America/Lima` y `UID` estable `<reservation_id>@spazia`. Solo incluye las reservas propias o los eventos públicos y cierres (INV-05).
- **Asistencia (IND-18, R22).** Compara inscritos con la ocupación medida del evento (máximo de capturas válidas en su ventana [SUPUESTO]), obtenida por `occupancy :: query` (`OccupancyQuery.spaceCountsPerMinute`, DPR-088 a). Sin capturas, la respuesta es `no_measurement` con valores nulos, nunca cero.
- **Límite por persona (DLT-028, DPR-088 d).** `BookingRateLimit` aplica una ventana fija de 1 minuto sobre la tabla común `rate_bucket` con el alcance `booking_user`: 10 escrituras por minuto en inscribir, crear y cancelar series y aceptar ofertas. Al superarlo responde 429 `rate_limited` con `Retry-After`. Cada módulo tiene su propio limitador sobre la tabla compartida, para no usar clases internas ajenas.

```mermaid
sequenceDiagram
  participant T as Tarea no_show_release
  participant B as booking (NoShowRelease)
  participant O as occupancy :: query
  participant W as WaitlistOffers
  participant N as notification
  T->>B: ejecutar (SKIP LOCKED, D-16)
  B->>O: capturas por minuto del espacio
  B->>B: margen desde max(inicio, creación); ¿sin check-in o mediana < 1?
  B->>B: reserva → released (no_show), libera la franja
  B-->>N: ReservationReleased (outbox)
  B->>W: ofrecer la franja al primero en espera
  W-->>N: WaitlistOfferIssued (outbox)
```

El diagrama muestra que la liberación y la oferta ocurren dentro de `booking` y que `notification` solo recibe hechos ya confirmados por el *outbox*.

### F5.3 · Eventos y avisos (D-17)
`booking` publica `WaitlistOfferIssued`, `ReservationReleased`, `ReservationSeriesOccurrenceConflicted` y `EventRegistrationChanged`. Decisión (DPR-091 a): los consumidores que convierten esos hechos en avisos viven en `notification/internal/booking/`, escritos por esta línea tras fusionar LOTE-F5-03 para usar su emisor de avisos sin dos dueños a la vez. Estado: implementados; los escenarios de aceptación de FE-05 y FE-06, que dependen de ellos, pasan en el entorno local (MEDIDO, 2026-11-29). Las reservas nacidas de una serie o de una oferta aceptada programan su recordatorio como una reserva normal: uno por ocurrencia (FE-04, CP-34, R23).

### F5.4 · Tablas y migraciones
| Migración | Contenido |
|---|---|
| `booking/V202611291000__booking_f5.sql` (LOTE-F5-01) | `event` suma `capacity`, `registration_open`, `registered_count`, `held_count` y `ck_event_capacity`; tablas `event_registration`, `reservation_series`, `reservation_series_occurrence` y `waitlist_entry` (con `ex_waitlist_entry_offer`); `reservation` suma `series_id`, `released_at` y `release_reason`; `booking_policy` suma `check_in_required` y `waitlist_offer_minutes` |
| `booking/V202611292021__booking_f5_release.sql` | `ck_reservation_released` en ambos sentidos: `released` exige fecha y motivo y los demás estados los exigen nulos; completa filas previas (DPR-082); índices `ix_reservation_no_show` e `ix_event_registration_event` |
| `scheduling/V202611292022__scheduling_booking_tasks.sql` | siembra las tareas globales `waitlist_offers` (cada minuto), `no_show_release` y `reservation_series` (diaria) (DPR-088 b) |
| `shared/V202611292023__shared_booking_rate_scope.sql` | agrega `booking_user` al CHECK de alcances de `rate_bucket` y conserva los anteriores |

La tabla muestra que cada migración vive en la carpeta del módulo dueño de la tabla que cambia: la siembra de tareas en `scheduling` y el alcance del límite en `shared`.

### F5.5 · Invariantes, pruebas y decisiones
- **Invariantes.** INV-04: ninguna escritura esquiva la exclusión (series, ofertas y liberación usan la misma inserción). INV-05: calendario e iCalendar sin datos de otras personas. INV-03: sin medición no se infiere ausencia. RS-08: ninguna sanción.
- **Pruebas del núcleo.** [`EventRegistrationApiTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/EventRegistrationApiTest.java) (20 rondas de 20 solicitudes simultáneas, 0 excesos), [`ReservationSeriesApiTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/ReservationSeriesApiTest.java), [`EventWaitlistApiTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/EventWaitlistApiTest.java), [`WaitlistOfferFlowTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/internal/waitlist/WaitlistOfferFlowTest.java), [`NoShowReleaseTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/internal/noshow/NoShowReleaseTest.java), [`SuggestionServiceTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/internal/suggest/SuggestionServiceTest.java), [`CalendarExportApiTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/CalendarExportApiTest.java) y `ModuleBoundariesTest` (CP-03). La validación RFC 5545 es estructural, sin analizador externo (DPR-088 c). Los escenarios protegidos de aceptación cubren FE-10, FE-07, FE-05, FE-06 y CP-34.
- **Especificación y decisiones.** SPEC-025; ADR-0001 (D-16, D-17); DPR-082, DPR-083, DPR-084, DPR-088 y DPR-091.
- **Verificación en la nube.** CP-34, lista de espera y liberación con el reloj de la base: [NO VERIFICADO] hasta LOTE-F5-08.

### F5.6 · Preguntas de defensa
1. **¿Cómo se garantiza que el aforo nunca se excede con 20 inscripciones simultáneas?** Con una sola sentencia condicional sobre el contador del evento y una restricción `CHECK` como segunda barrera, no con una lectura previa. La prueba repite 20 rondas de 20 solicitudes y acepta solo una por ronda. Ver [`EventSeats`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/internal/events/EventSeats.java) y [`EventRegistrationApiTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/EventRegistrationApiTest.java).
2. **¿Puede una serie o una oferta aceptada crear una reserva superpuesta?** No: ambas usan la misma política y la misma inserción que una reserva suelta, y la exclusión de la base rechaza el choque, que en una serie se informa como conflicto. Ver [`SeriesService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/internal/series/SeriesService.java) y [`ReservationSeriesApiTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/ReservationSeriesApiTest.java).
3. **¿Qué pasa si dos aceptaciones de la misma oferta llegan a la vez?** La entrada se bloquea al leerla; la segunda encuentra `accepted` y devuelve la misma reserva. Ver [`WaitlistService`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/internal/waitlist/WaitlistService.java) y [`WaitlistOfferFlowTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/internal/waitlist/WaitlistOfferFlowTest.java).
4. **¿Por qué el margen de ausencia corre desde max(inicio, creación)?** Porque una oferta aceptada con la franja ya empezada crearía una reserva que nacería vencida y se liberaría al instante, lo que anularía la oferta (DPR-084). Contar desde la creación le da a esa persona el mismo margen que a cualquiera (DPR-091 b). Ver [`NoShowRelease`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/internal/noshow/NoShowRelease.java) y `lateReservationKeepsItsOwnMargin` en [`NoShowReleaseTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/internal/noshow/NoShowReleaseTest.java).
5. **¿La liberación por ausencia castiga a la persona?** No: no registra sanción ni cuenta para las cuotas, y sin medición válida no se libera (INV-03, RS-08). Ver [`NoShowReleaseTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/booking/internal/noshow/NoShowReleaseTest.java).

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/`.

## F5 · Política desde plantilla (LOTE-F5-07, SPEC-030 R6, FE-81)
[`TemplatePolicyCopier`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/internal/TemplatePolicyCopier.java) escucha `space.SpaceCreatedFromTemplate` en la transacción del alta. Si el perfil dice `reservable: true`, valida la política con `Policy.issues()` y la guarda como política propia del espacio (auditoría `booking_policy.set` con `source=template`); una política inválida lanza `space.TemplateProfileRejected`, revierte el alta y responde 422 en `profile.booking_policy.<campo>`. Si dice `reservable: false` (semillas «Parque» y «Explanada»), no copia política: registra el espacio en `booking_disabled_space` (`V202611300100`, clave primaria `space_id`) y audita `booking.disabled`. Mientras siga ahí, `ReservationService.book` responde 409 `space_not_reservable`, y como series y ofertas de la lista de espera reservan por esa misma vía, tampoco crean reservas. Fijar después la política (PUT de la política de reservas) borra la marca y vuelve reservable el espacio. Pruebas: `SpaceTemplateFlowTest` (en `space`), incluido `notReservableProfileLeavesSpaceWithoutBookings`.

## F5 · Cimientos (LOTE-F5-01)
La migración [`V202611291000`](../../../backend/src/main/resources/db/migration/booking/V202611291000__booking_f5.sql) suma, sin alterar la exclusión de franjas (INV-04), el cupo e inscripción a eventos, las series, la lista de espera y el motivo de liberación o cancelación. Publica [`EventCapacity`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/api/EventCapacity.java) para consultar el cupo sin leer tablas ajenas; un cupo nulo significa «sin cupo declarado», no cero. El comportamiento se describe en la sección F5 de eventos y series.

## CAMBIO-021 · Disponibilidad con variables y valores vigentes
`GET /api/v1/spaces/{space_id}/availability` añade `expected_condition.variables[]` en cada franja (también en la que está en curso) y `current[]` con el valor, nivel y hora de cada variable habilitada. `booking` solo declara el puerto `ExpectedConditionSource`; lo implementa `recommendation`. La franja en curso sigue sin poder reservarse.
