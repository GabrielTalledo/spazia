# EV-041 · Vistas por rol en prod (CDN) a 1366 y 390 px, LCP/CLS/INP (LOTE-F3-08)

Fecha: 2026-11-27 (Lima). Comando: `SHOTS=docs/evidence/figs_f3_08 node tools/measure/f2-cloud/ui_f3.mjs docs/evidence/EV-ui_f3_cruda.json` (una corrida, sesiones SD-11 reemitidas justo antes con `send-command tesis-spazia-prod-issue-test-sessions`; sin secretos en salidas). Crudo: `docs/evidence/EV-ui_f3_cruda.json` (44 filas: 22 rutas x 2 anchos). Capturas: `docs/evidence/figs_f3_08/` (44 PNG).

## Diagnóstico del 401 (MEDIDO)
- Las sesiones recién emitidas (17:35 UTC, vigencia absoluta 2 h, inactividad 8 h; `SessionService`/`SessionDirectory`) devolvían 401 en `/api/v1/me` a los 4 min, sin vencimiento posible: la causa no es expiración por inactividad ni absoluta.
- Causa probable confirmada: el arnés pulsa los primeros botones de cada vista y entre ellos «Cerrar sesión»; `DELETE /api/v1/auth/sessions/current` borra la fila (RNF-13). Con el cierre bloqueado en el arnés se contaron 6 intentos (operator /ops/logs; admin /panel, /admin/audit, /admin/backup, /admin/users, /admin/spaces, todos a 1366 px) y las sesiones siguieron en 200 al terminar (`/me` 200 en los tres roles).
- Reemisión: `send-command` fue aceptado y terminó en Success (`Status=Success`).

## Resultados (MEDIDO, n = 44 cargas)
| Métrica | 1366 px | 390 px | Criterio | Veredicto |
|---|---|---|---|---|
| LCP máx. | 1920 ms | 1548 ms | ≤ 2500 ms | cumple |
| INP máx. (PerformanceObserver `event`, interacciones con `interactionId`) | 40 ms | 32 ms | ≤ 200 ms | cumple |
| CLS máx. | 0,112 (operator /ops/devices) | 0,801 (admin /admin/backup) | ≤ 0,1 | **no cumple** (2 de 44) |
| Desborde horizontal | 0 | 0 | 0 | cumple |
| `/me` ≠ 200 al final de la carga | 3 (user, 504) | 1 (user, 504) | 0 | **no cumple** |

- 504 en `/api/v1/me` del usuario en 5 cargas (4 terminaron con `/me` = 504: /panel, /bookings, /notices a 1366 y /panel a 390; en /bookings a 390 hubo un 504 y `/me` terminó en 200; correcciones al crudo `EV-ui_f3_cruda.json`, 2026-11-27) — (user /panel, /bookings, /notices a 1366; /panel, /bookings a 390), con 1 a 2 errores de consola por carga; reintentado después: 200 en 0,24 a 1,3 s. Causa no establecida [NO VERIFICADO] (transitorio de origen o CDN al inicio de la corrida).
- Las 10 cargas con `ERR_FAILED` en consola son el cierre de sesión abortado por el propio arnés (artefacto), y en admin /panel a 1366 la vista terminó en `/login` por esa razón.
- Rutas que muestran «Esta sección se está preparando» (7): /ops/comms, /ops/detection, /admin/costs, /admin/models, /admin/ai, /admin/api, /admin/nodes. Su E2E funcional no se puede dar por cumplido.
- Alcance: «E2E por rol» se midió como carga y recorrido de vistas (sin flujos de escritura). Los flujos de tareas/reportes con acciones no se ejercieron en esta corrida [NO VERIFICADO].
