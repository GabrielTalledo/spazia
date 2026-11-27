# EV-029 a EV-031 · QA en la nube de F2, API por rol (extracto)

Arnés: `tools/measure/f2-cloud/run.py` (`lib.py`, `e2e_api.py`, `part_booking.py`, `part_more.py`). Destino: CDN de `prod`, 2026-11-26 21:40–21:50 (Lima). Sesiones SD-11 leídas de SSM sin imprimirlas.
El JSON crudo de la corrida buena lo sobrescribieron las corridas posteriores (ver «Incidente»); lo de abajo es el extracto de la consola.

## EV-029 · corrida `space booking` con admin recién verificado por TOTP: 49 de 50 casos OK
OK (MEDIDO): FE-80 (user y operador 403 al crear; capacidad -1 rechazada; alta; PATCH color/descripción), FE-106 (ficha con capacidad y horario, API),
FE-83 (asignar operador; /me lo refleja al instante; el operador solo lista su espacio; espacio ajeno 403/404), FE-104 (user 403; polígono autointersectado
rechazado; válido aceptado; versión obsoleta 409; versión incrementa), FE-50 (capas con rangos y zonas, API), FE-08 (user 403; política incoherente y
slot_minutes=0 rechazadas; lectura), FE-01 (franjas con `status` y `expected_condition`; reservada y cancelada cambian de estado), FE-02 (reserva; misma franja 409;
segunda del día rechazada; cupo; pasado; «Mis reservas»), FE-03 (cancelar libera la franja al instante), FE-22 (mantenimiento bloquea y rechaza reservas; retirarlo libera).
FALLA: FE-09 aviso (`GET /me/notifications` = 404; el aviso es de F3 por diseño, NE-03; el cierre sí devuelve afectadas y las reservas dejan de estar confirmadas: 1 de 2 sub-comprobaciones).

## EV-030 · CP-07: 20 solicitudes simultáneas (3 roles, 20 hilos) a una misma franja: exactamente 1 aceptada (cumple, n=20)

## EV-031 · corrida `more` (sin admin vigente: operador sin asignación)
OK: FE-40 y FE-72 (200; sin datos vivos responde `no_recent_data`), CP-10 series 1 h/1 d/30 d/365 d con ≤ 500 puntos, cabeceras PV-07(d) (HSTS, CSP, nosniff, referrer, permissions, COOP),
CSRF/Origin ajeno rechazados, /spaces sin sesión 401. No ejecutable por falta de admin: CP-21 y FE-105, FE-43, FE-44 (403 al operador sin asignar: comportamiento correcto, prueba inválida).
## Incidente
Girar el TOTP del admin (`/auth/sessions/totp`) rota y revoca la sesión SSM; la corrida siguiente recibió 401 y la reemisión (`send-command` de `...-issue-test-sessions`) la denegó el entorno.
Quedan espacios «QA F2 espacio HHMMSS» sin archivar (requiere admin).
