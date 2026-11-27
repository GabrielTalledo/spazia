# Módulo `booking`

**Estado.** Implementado en LOTE-F2-06 (política, disponibilidad, reservas, cierres y mantenimientos, límite diario por persona). En F3 los avisos de cierre los entrega `notification` (consume `ClosureScheduled`) y se añade el índice `ix_reservation_space_start (space_id, starts_at)` (`V202611271400`, LOTE-F3-03) para las estadísticas y la exportación de reservas.

## 1. Responsabilidad
Política de reservas, calendario, reservas, cierres, mantenimientos y eventos. Fuente: 06 §3. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública vacía por ahora (el paquete raíz `pe.edu.pucp.tesis.spazia.booking` solo contiene `package-info.java`; la implementación irá en `booking/internal/`). Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `space`, `audit`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`booking_policy`, `calendar_slot`, `reservation`, `closure` y `event` (`V1_07`); F3 añade `ix_reservation_space_start` (`V202611271400`).

## 4. Eventos
Ninguno publicado ni consumido todavía. Las relaciones previstas están en `docs/architecture/c4-components.md`.

## 5. Invariantes que protegerá
Protegerá la ausencia de solapes de reserva y que un cierre notifique por evento y no por llamada directa.

## 6. Pruebas
Hoy solo `ModuleBoundariesTest` (Spring Modulith `verify()`, CP-03), que comprueba las fronteras de este módulo junto con las de los demás. Las pruebas de dominio llegan con la implementación.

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

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/booking/`.
