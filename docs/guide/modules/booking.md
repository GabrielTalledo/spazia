# Módulo `booking`

**Estado.** Implementado en LOTE-F2-06 (política, disponibilidad, reservas, cierres y mantenimientos, límite diario por persona). En F3 los avisos de cierre los entrega `notification` (consume `ClosureScheduled`) y se añade el índice `ix_reservation_space_start (space_id, starts_at)` (`V202611271400`, LOTE-F3-03) para las estadísticas y la exportación de reservas.

## 1. Responsabilidad
Política de reservas, calendario, reservas, cierres, mantenimientos y eventos. Fuente: 06 §3. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública (paquete raíz): eventos `ClosureScheduled`, `ReservationConfirmed`, `ReservationCancelled` y `ReservationChanged`; puertos `ExpectedCondition`/`ExpectedConditionSource` y `ReservationLookup`; e interfaz con nombre `booking :: query` (`BookingQuery`, F4). La implementación está en `booking/internal/`. Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `audit`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`booking_policy`, `calendar_slot`, `reservation`, `closure` y `event` (`V1_07`); F3 añade `ix_reservation_space_start` (`V202611271400`).

## 4. Eventos
Publica `ClosureScheduled` (F2) y, desde F4, `ReservationConfirmed` y `ReservationCancelled` (ver «F4»); no consume eventos. Relaciones: `docs/architecture/c4-components.md`.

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

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/`.
