# SPEC-008 · Panel del espacio con datos reales

| Campo | Valor |
|---|---|
| **Fase** | F1 |
| **Estado** | borrador |
| **FE** | FE-39, FE-42, FE-45 (nivel A) |
| **RF** | RF-07, RF-08, RF-14 |
| **RNF** | RNF-01 (vista: edad visible), RNF-03 (cliente) |
| **D** | D-08 (estado en vivo, clases de caché), D-25 (idioma por capa) |
| **INV** | INV-03, INV-05 |
| **PV/CP** | CP-01 (contrato 1.4.0) · X-19 · OC-03 · IUI-F0-02, 03, 05, 06, 07, 09, 10, 11 |
| **SD** | ninguno |
| **Deltas activos** | DLT-021, DLT-029 (importación del MVP), DLT-022 (R11 con emulador), DLT-037 (404/403) |
| **Fuentes leídas íntegras** | 02 §5, §5.1, §5.2 (L287–L316), RF-07/08 (L225–L226), RNF-01/03, NE-01; 02 §8.5 (calidad del conteo); 03 D-08 (L942–L1017), OC-03, INV-03, INV-05; SPEC-004 R7, R8, R10, R11, §2.7–§2.11; SPEC-006 R19–R23; OpenAPI 1.3.0 (`/current`, `/series`, `/occupancy/series`, `/stream`, `Space`, `SpaceSummary`, `OccupancyState`, `OccupancyPoint`, `Me`); `contracts/schemas/occupancy.v1.schema.json`; contrato LOTE-F1-09 y su análisis |

Marcas: [SUPUESTO], «Pregunta abierta:», [NECESITA ACLARACIÓN]. Cifras con MEDIDO, CALCULADO o ESTIMADO.

## 1. Requisitos

**Historias.** Como `user`, quiero ver las condiciones y la ocupación actuales de un espacio público, con su edad, para decidir si voy. Como `operator`, quiero lo mismo para mis espacios y su historial para comparar días. Como `admin`, quiero el mismo panel de cualquier espacio y, si no hay ninguno, la acción para registrarlo.

**Requisitos.**
- **R1.** Cuando se abre `/panel?space=<slug>`, el sistema debe resolver el *slug* con `listSpaces` (filtrada por el servidor según el rol) y usar su `space_id` en todas las rutas; sin parámetro, debe elegir el primer espacio de la lista y escribirlo en la URL. (Contrato 09 dec. 1; hallazgo 3)
- **R2.** Cuando el *slug* no está en la lista del actor (ajeno o inexistente) o el servidor responde 404 o 403 en `/current`, el sistema debe mostrar la vista «no encontrada», idéntica en contenido y título a la de una ruta inexistente, sin revelar el nombre del espacio. (INV-05, R7, DLT-037, IUI-F0-03)
- **R3.** Cuando hay variables habilitadas (`/spaces/{id}/variables`), el sistema debe mostrar una celda por variable con valor, unidad, edad relativa («hace 2 min»), categoría con la palabra «orientativa» para UV y calor, y mini gráfico. (FE-39, RF-07, FE-82, dec. 4)
- **R4.** Cuando `value` es nulo o `stale` es verdadero, el sistema debe mostrar «Sin dato», borde discontinuo y la edad del último dato; nunca 0 ni celda vacía. (INV-03, RNF-01)
- **R5.** Cuando hay conteo, el sistema debe mostrar el nivel del servidor (libre, moderada, llena; RF-14), el rango `count_low`–`count_high` y la calidad del conteo; sin conteo (`count` nulo), «Sin dato» con edad. (FE-45, dec. 5; hallazgo 1)
- **R6.** Cuando `Space.capacity` y `count` existen, el sistema debe dibujar el anillo de ocupación sobre el aforo (`count / capacity`); si falta alguno, no hay anillo y se mantienen nivel, rango y calidad. (SPEC-004 L69; hallazgo 2)
- **R7.** Cuando se elige un rango del historial (1 h, 1 d, 7 d, 30 d, 1 año), el sistema debe pedir la serie sin `granularity`, aceptar la que devuelva el servidor (≤ 500 puntos), rotularla, mostrar `n` por punto, la completitud y los huecos como hueco, nunca como línea a cero; no pagina. (FE-42, RF-08, SPEC-006 R20; hallazgo 4)
- **R8.** Cuando se calcula la ventana de una serie, el sistema debe alinear `from` y `to` a la rejilla de 5 min. (X-19)
- **R9.** Cuando el flujo `/api/v1/stream` está abierto, el evento `state` (`CurrentConditions`) debe escribir la caché del estado actual sin petición, y solo invalidar las series del mismo espacio; al reconectar, envía `Last-Event-ID`, respeta `retry` y relee ante `resync`. (D-08; hallazgo 5)
- **R10.** Cuando se pierden dos latidos de 15 s o el flujo falla, el sistema debe pasar a sondeo cada 30 s con `If-None-Match` y mostrar el estado de conexión (en vivo, sondeo, sin conexión); en reposo, ≤ 3 peticiones por minuto. (D-08, OC-03, RNF-03)
- **R11.** Cuando se abre el panel, los gráficos deben cargarse por `import()` diferido, leer los tokens, repintarse con `spazia:prefs` y traer tabla accesible equivalente. (Dec. 3, SPEC-004 R8)
- **R12.** Cuando se dibuja el panel en F1, debe tener fila 1 de condiciones, fila 2 con gráfico del día, franja del día y módulo de ubicación y montaje, y fila 3 con ocupación, perfil e historial; sin huecos ni rótulos de alertas o mapa. (Dec. 7, SPEC-004 §2.10)
- **R13.** Cuando se usa el marco, debe ofrecer selector de espacio y aviso superior en la cabecera, menú móvil con foco gestionado y botón de cerrar, esqueletos con la forma final, título por vista, enlace «Ir al contenido» y estado vacío por rol con acción (admin: «Registrar un espacio»). (Dec. 8, IUI-F0-02/05/06/07/09/10/11)
- **R14.** Cuando se crea una vista o componente con equivalente en el MVP, el sistema debe importarlo un archivo a la vez, adaptarlo y registrarlo (§5). (Dec. 9 y 10, DLT-029)

**Criterios de aceptación.**
- **R1/R2.** Dado `user` sin el espacio B en su lista, cuando abre `/panel?space=b`, entonces ve el mismo contenido y título que en `/nope`; dado `user` en `/ops/devices`, idem.
- **R3/R4.** Dado `/current` con `value: null`, cuando se pinta, entonces la celda dice «Sin dato», tiene borde discontinuo y edad, y el texto «0» no aparece en ella.
- **R5.** Dado `OccupancyState` con rango y `quality: low_confidence`, entonces se leen nivel, rango y «calidad»; dado `quality` ausente, entonces la calidad sale de la cobertura `n_valid/n_expected` del último punto del perfil.
- **R6.** Dado `capacity: 120` y `count: 30`, entonces el anillo marca 25 %; dado `capacity` ausente, no hay anillo.
- **R7.** Dado 1 año, entonces se dibujan ≤ 500 puntos, la granularidad está rotulada, la tabla tiene los mismos puntos y un punto con `n = 0` aparece como hueco.
- **R8.** Dada la hora 10:07:31, entonces `to` = 10:05:00 y `from` cae en la rejilla de 5 min.
- **R9/R10.** Con reloj falso: un `state` actualiza la caché con 0 peticiones; 2 latidos perdidos → sondeo a 30 s con `If-None-Match`; en reposo ≤ 3 peticiones/min (MEDIDO en prueba).
- **R11–R13.** Criterios 1–6 de `politicas/interfaz.md` medidos con lo que existe; `npm run budget` dentro de SPEC-004 §2.11.

**Fuera de alcance.** Alertas, recomendaciones, mapa y multi-espacio (FE-98, F2); índice FE-40 (F2); cuenta e ingreso (F2); cifras p95 en la nube (LOTE-F1-11).

## 2. Diseño

- **Contratos.** Decisión: se agrega, en OpenAPI **1.4.0** (cambio único con LOTE-F1-10, `.dev/lotes/LOTE-F1-10/cambio-contrato.md`), `OccupancyState.quality` opcional y nulo con el enum de `occupancy/1` (`ok`, `low_confidence`, `degraded_light`, `skipped`, `fallback`, `error`). Motivo: FE-45 pide «calidad del conteo» y 02 §8.5 la define como esa bandera, que ya se guarda en `occupancy_count.quality`; la cobertura `n_valid/n_expected` es completitud, no calidad, y queda como respaldo si el campo falta. Para el espacio, el servidor informa la peor bandera de las zonas en la última captura [SUPUESTO]. También se declaran `ETag` y 304 en `/current`, `/series` y `/occupancy/series` (el núcleo ya los envía). `/stream` y el evento `state` existen en 1.3.0 (`x-sse-events`: `state`, `alert`, `command`, `heartbeat`, `resync`): hallazgo 5 resuelto sin cambio. `Space.capacity` existe: hallazgo 2 sin cambio.
- **Granularidad.** Decisión: el cliente no envía `granularity` ni pagina; el servidor eleva a la más fina que cabe en 500 (regla vigente: minuto si ≤ 500 min, hora si ≤ 500 h, si no día). CALCULADO: 1 h → 60 min; 1 d → 24 h; 7 d → 168 h; 30 d → 30 días; 1 año → 365 días.
- **Módulos.** Solo `frontend/`: `src/api/` (cliente tipado), `src/live/` (SSE y políticas por clase), `src/app/` (marco), `src/routes/panel/**`, `src/charts/**`. El núcleo solo cambia por el cambio de contrato (tarea del `dev-backend` de LOTE-F1-10).
- **Datos y migraciones.** Ninguna para el panel; `quality` sale de `occupancy_count`.
- **Eventos.** Consume SSE `state`, `heartbeat`, `resync`.
- **Seguridad.** El servidor filtra `listSpaces` y `/current` por rol (público: espacios públicos activos); el cliente no decide alcance, solo trata 404 y 403 igual (R2).
- **Observabilidad.** Errores de cliente al registro de la web ya existente; sin datos personales.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Base compartida: ADR-0008, cliente tipado, `QueryClient` por clase, SSE con latido y paso a sondeo | R9, R10 | Vitest con reloj falso (D-08, OC-03) |
| T2 | Marco: resolución del *slug*, guarda «no encontrada», selector, aviso, menú, esqueletos, títulos, salto | R1, R2, R13 | `INV-05_ruta-no-permitida` (protegido) |
| T3 | Celdas de condición y gráfico del día con franja | R3, R4, R11, R12 | `FE-39_panel-edad-sin-dato` (protegido) |
| T4 | Ocupación con nivel, rango, calidad y anillo | R5, R6 | `FE-42_panel-historial-ocupacion` (protegido) |
| T5 | Historial con 5 rangos, rejilla de 5 min y tabla | R7, R8, R11 | `FE-42_panel-historial-ocupacion` (protegido) |
| T6 | E2E y axe a 1366, 1920 y 390, claro, oscuro y «Clásico»; R11 de SPEC-004 con emulador | R11–R13 | `npm run e2e`, `npm run budget` |

Invariantes y su prueba: INV-03 → `FE-39_*` y `FE-42_*`; INV-05 → `INV-05_ruta-no-permitida`.

## 4. Verificación

- **Comandos.** `cd frontend && npm ci && npm run lint && npm test && npm run build && npm run budget && npm run e2e`; escenarios con `node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/frontend/<archivo>` (solo el `qa`); CP-01 con 1.4.0.
- **Esperado.** Todo verde; axe 0 graves o críticas; 0 términos vetados.
- **Evidencia.** EV-### de presupuesto del paquete y de LCP, INP y CLS en `prod` (MEDIDO, verificación en la nube).
- **Capturas.** FIG-### del panel a 1366, 1920 y 390 en claro y oscuro y «Clásico», rol `user`; pie «datos del nodo emulado».

## 5. Antecedente en el prototipo

Rama `feat/panel-moderno` del MVP (obra del tesista; consulta con `consulta-mvp`). Importaciones previstas, un archivo a la vez y solo tras `no_copia.py indexar`: la vista del panel, las tarjetas de condición, el módulo de ocupación, el contenedor de gráfico y el selector de espacio, si existen en esa rama [SUPUESTO: la lista exacta «se importa / se recrea» la fija el `disenador-ui` en la tarea 2 del lote]. Adaptación obligatoria: textos por `t()` (FE-96), términos vetados, tokens y radio de 6 px, accesibilidad (tabla equivalente, foco), presupuesto y tipos de `contracts/openapi`. Se mejora: «Sin dato» en lugar de 0, edad visible, anillo solo sobre aforo. Cada archivo con fila en `.dev/policy/frontend_importados.csv` e `imported_from_mvp` en la procedencia. Nada fuera de `frontend/`.

## 6. Riesgos

- Los escenarios simulan la API según OpenAPI 1.3.0: si la simulación no trae `quality`, rige el respaldo por cobertura (R5). Probabilidad media, impacto bajo.
- 30 d a día da 30 puntos: menos detalle que a hora; aceptable por RF-08. Pregunta abierta: ¿se prefiere 6 h para 30 d en el panel? Exigiría un valor nuevo de granularidad.
- La peor bandera por espacio es [SUPUESTO]; alternativa: la de la zona con más personas.
- Presupuesto del paquete con la librería de gráficos: se mide en T6; se mitiga con carga diferida.
- Discrepancias del contrato 09 a corregir por el orquestador: dice «OpenAPI 1.1.0, `contracts/` no se toca» (la versión vigente es 1.3.0 y pasa a 1.4.0) y cita SPEC-004 «§2.12» para el presupuesto (es §2.11).
