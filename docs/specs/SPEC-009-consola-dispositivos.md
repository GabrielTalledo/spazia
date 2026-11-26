# SPEC-009 · Consola de dispositivos `/ops/devices`

| Campo | Valor |
|---|---|
| **Fase** | F1 |
| **Estado** | borrador |
| **FE** | FE-55, FE-101 (nivel A); FE-51, FE-58 (nivel B) |
| **RF** | RF-04, RF-06, RF-29 (enlace) |
| **RNF** | RNF-04 (convergencia p95 ≤ 5 s, medida en LOTE-F1-11) |
| **D** | D-08, D-25 |
| **INV** | INV-03, INV-05, INV-08 |
| **PV/CP** | CP-15 (vista), CP-18 (publicado y graficado), CP-01 (contrato 1.4.0) |
| **SD** | ninguno |
| **Deltas activos** | DLT-009 (aviso térmico 70 °C), DLT-020, DLT-021, DLT-029, DLT-036 (ruta espejo del operador), DLT-037 (404/403) |
| **Fuentes leídas íntegras** | 02 §5.8 (L387–L405), RF-04, RF-06, RF-29 (L222–L247), NE-08, L622; 03 L818 (latido; limitación térmica 80–85 °C), D-08 (L942–L1017), INV-05, INV-08; 04 CP-15, CP-18; SPEC-004 §2.9; SPEC-006 R19–R28, R35, R45–R48; `node-config.v2.schema.json`; OpenAPI 1.3.0 (rutas de `devices`); contratos LOTE-F1-06, 08 y 10 |

Marcas: [SUPUESTO], «Pregunta abierta:», [NECESITA ACLARACIÓN]. Cifras con MEDIDO, CALCULADO o ESTIMADO.

## 1. Requisitos

**Historias.** Como `operator`, quiero ver el estado de los nodos de mis espacios y cambiar su configuración para mantenerlos midiendo. Como `admin`, quiero ver todos los nodos, distinguir los emulados y revisar 30 días de salud para anticipar fallas.

**Requisitos.**
- **R1.** Cuando se abre `/ops/devices`, el sistema debe listar con `listNodes` una fila (`node-row`) por nodo visible para el actor: nombre, espacio, estado del enlace, versión, última conexión con edad, cola local y versión de configuración aplicada. (FE-51, SPEC-004 §2.9)
- **R2.** Cuando `display_name` es nulo, el sistema debe rotular «Nodo de <espacio> N», con N el orden por fecha de alta en ese espacio; nunca muestra `node_id`. (Constitución 10, contrato 10 dec. 3)
- **R3.** Cuando se abre `/ops/devices/:nodeId` (también por URL directa), el sistema debe mostrar la ficha con pestañas (`role=tab`) «Configuración», «Telemetría» y «Eventos».
- **R4.** Cuando el nodo no existe, es de otro espacio o el servidor responde 404 o 403, el sistema debe mostrar el mismo estado vacío (`node-sheet-missing`, mismo texto, sin datos del nodo). (INV-05, DLT-037)
- **R5.** Cuando la consola está abierta, el sistema debe sondear `listNodes` y `getNode` cada 30 s con `If-None-Match` y reflejar un cambio de estado en ≤ 30 s; el evento SSE `command` actualiza la caché de órdenes. (FE-51, D-08)
- **R6.** Cuando se edita la configuración, el formulario (`node-config-form`) debe generarse de `node-config/2` y permitir solo los campos editables (§2); un valor fuera del esquema marca el campo con `aria-invalid` y bloquea el guardado (0 PUT). (FE-55, CP-15)
- **R7.** Cuando se guarda (`config-save`), el sistema debe usar `PUT /spaces/{space_id}/nodes/{node_id}/config` si el rol es `operator` y `PUT /nodes/{node_id}/config` si es `admin`, enviando la configuración completa con los campos no editables y desconocidos intactos. (RF-04, SPEC-006 R24)
- **R8.** Cuando el servidor responde 422, el sistema debe mostrar cada mensaje junto a su campo con `aria-invalid`; con 409, avisar que la configuración cambió y releerla.
- **R9.** Cuando el servidor acepta (202), el sistema debe mostrar `version + 1`, las diferencias `desired`/`reported` campo a campo y el indicador `config-sync` con `data-in-sync`; relee cada 5 s hasta `in_sync` o 60 s, sin recargar la página, y vuelve al reposo (OC-03). (RF-04, CP-15)
- **R10.** Cuando se elige 24 h, 7 d o 30 d en «Telemetría», el sistema debe pedir `GET /nodes/{node_id}/heartbeats/series?metric&from&to` por métrica y dibujar CPU, memoria, disco, temperatura del SoC, cola local, latencia de inferencia y proporción de capturas válidas, cada una con tabla accesible y umbral de aviso. (FE-101, CP-18)
- **R11.** Cuando un punto tiene `n = 0` o `mean` nulo, el sistema debe dibujarlo como hueco, nunca 0, y exponer su cantidad en `data-gaps` del gráfico (`chart-soc_temp_c`). (INV-03)
- **R12.** Cuando se abre «Eventos», el sistema debe listar con cursor y hora local, con filtro por tipo; una orden muestra su vigencia y `expired` cuando vence, sin ofrecer reenviarla como la misma. (FE-58, INV-08)
- **R13.** Cuando el actor es `admin` y `is_emulated` es verdadero, el sistema debe mostrar la insignia «Nodo emulado» y, si la compilación declara la dirección, el enlace a la interfaz del emulador; al `operator`, nunca. (R35, RF-29, Constitución 10)
- **R14.** Cuando `quarantine_state` no es nulo, el sistema debe mostrarlo como estado (la acción es de F2).

**Criterios de aceptación.**
- **R1/R2.** Dado `operator` de A, entonces solo hay filas de A y ningún texto con forma de UUID; dado `display_name` nulo, se lee «Nodo de A 1».
- **R4.** Dado `operator` en la URL de un nodo de B o de un id inexistente, entonces ambos muestran `node-sheet-missing` con el mismo texto.
- **R5.** Dado un nodo que pasa a `offline`, entonces la fila cambia en ≤ 30 s (reloj falso).
- **R6–R9.** Dado `publishing.every_s = 10`, entonces `aria-invalid` y 0 PUT; dado 120 y 422 del servidor, entonces el mensaje se ve junto al campo; dado 202, entonces `version + 1` y `data-in-sync` pasa a `true` sin recargar.
- **R10/R11.** Dado «30 d», entonces se pide la serie con ventana ≈ 30 d, se dibujan ≤ 500 puntos y `data-gaps` iguala los puntos con `n = 0`.
- **R13.** Dado `admin`, «Nodo emulado» visible; dado `operator`, ausente.

**Fuera de alcance.** Órdenes desde la interfaz (FE-56), alta guiada (FE-52), cuarentena como acción, notificaciones por evento (F2), salud de flota (FE-60), modos (FE-59); CP-18 y RNF-04 medidos en la nube (LOTE-F1-11).

## 2. Diseño

- **Contratos (OpenAPI 1.4.0, aditivo; `.dev/lotes/LOTE-F1-10/cambio-contrato.md`).** `Node.display_name` (string|null, ≤ 80; escribible por el `admin` en `registerNode` y `updateNode`); `Node.queue_depth` (integer|null, del último latido; FE-51); `Node.quarantine_state` (`quarantined`|`cut`|null); `ETag` y 304 en `listNodes` y `getNode`. Decisión: `ETag` es requisito, no supuesto. Motivo: D-08 lo pide para el sondeo y `shared/ETags` ya existe. Filtro opcional `kind` en `listNodeEvents`. Ruta nueva `GET /api/v1/nodes/{node_id}/heartbeats/series` con `metric` (`cpu_pct`, `mem_pct`, `disk_pct`, `soc_temp_c`, `queue_depth`, `inference_p95_ms`, `valid_capture_ratio`), `from`, `to`; respuesta `NodeMetricSeries` = `metric`, `unit`, `bucket_s`, `points` (`SeriesPoint`, ≤ 500), `completeness`, `next_cursor` nulo. Decisión: esquema nuevo y no `Series`. Motivo: el enum `minute|hour|day` no expresa 6 h; cambiarlo no sería aditivo.
- **Cubetas.** Decisión: el servidor elige por amplitud: ≤ 24 h → 5 min (288 puntos), ≤ 7 d → 1 h (168), ≤ 30 d → 6 h (120) (CALCULADO); huecos con `mean` nulo y `n = 0`. La ventana se recorta a la retención de `node_heartbeat` (30 días, RF-06, `purge_node_heartbeat`); 422 si `from ≥ to`.
- **Campos editables.** Decisión: `sampling.read_every_s`, `publishing.*` (incluido `every_s` 30..3600), `schedule.*`, `alarms.local_display`, `alarms.local_sound`, `display.page_every_s`. Solo lectura: `variables` (FE-82, catálogo), `offline_rules`, `display.pages`, `vision` (módulo de conteo, F4). Motivo: lo demás tiene dueño en otro lote; el esquema abierto obliga a preservar lo desconocido.
- **Umbrales FE-101.** SoC: aviso 70 °C (DLT-009), crítico 80 °C (03 L818). Cola local: 1000 (`queue_high` del agente). Disco 85 %, CPU 90 % sostenido, memoria 90 %, capturas válidas < 0,8: [SUPUESTO], constantes en `frontend/src/routes/devices/` con «Pregunta abierta:» al tesista.
- **Módulos.** `devices` (consulta agregada, vista de `Node`, migración); `frontend/src/routes/devices/**`. Sin dependencias nuevas entre módulos.
- **Datos.** Migración aditiva `devices/V20*__node_display_name.sql`: `node.display_name varchar(80)` nula. `queue_depth` se lee del último latido; sin columna nueva.
- **Eventos.** Sin evento SSE `node` en F1 (Pregunta abierta en contrato 10; recomendación: no).
- **Seguridad.** Serie con la autorización de `getNode` (`admin` todos; `operator` sus espacios; ajeno 404/403). `is_emulated` solo al `admin`.
- **Observabilidad.** Métrica de latencia de la serie en el registro del núcleo; sin datos personales.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Contrato 1.4.0, migración, vista de `Node`, `ETag`, filtro `kind` | R1, R2, R5, R12, R14 | CP-01; prueba de `devices` (operador ajeno → 404/403) |
| T2 | Serie agregada de latidos | R10, R11 | Prueba de `devices`: 30 d → 120 puntos, hueco `null` con `n = 0` |
| T3 | Lista y ficha con estado vacío único | R1–R5, R13, R14 | `INV-05_consola-alcance` (protegido) |
| T4 | Formulario de configuración y sincronía | R6–R9 | `FE-55_consola-config-reportada` (protegido) |
| T5 | Telemetría y eventos | R10–R12 | `FE-101_consola-nodo-emulado` (protegido) |
| T6 | E2E y axe a 1366, 1920 y 390 | todos | `npm run e2e` |

Invariantes y su prueba: INV-05 → `INV-05_consola-alcance` y prueba de `devices`; INV-03 → `FE-101_*` y prueba de la serie; INV-08 → Vitest de la pestaña «Eventos» (orden `expired` sin reenvío).

## 4. Verificación

- **Comandos.** `cd backend && ./mvnw -B -ntp verify`; `check_migrations.py`; `node --experimental-strip-types --test tools/acceptance/contracts/*.spec.ts` (CP-01 con 1.4.0); `cd frontend && npm run lint && npm test && npm run build && npm run budget && npm run e2e`; escenarios del lote (solo el `qa`).
- **Esperado.** Todo verde; 0 `node_id` visibles; axe sin graves.
- **Evidencia.** EV-### de CP-15 y CP-18 en la nube y convergencia p95 (LOTE-F1-11).
- **Capturas.** FIG-### de lista y ficha a 1366 y 390, claro y oscuro, roles `operator` y `admin`.

## 5. Antecedente en el prototipo

`feat/panel-moderno`: vistas de nodos y de estado como punto de partida, un archivo a la vez tras `no_copia.py indexar` [SUPUESTO: la lista «se importa / se recrea» la fija el `disenador-ui` en la tarea 4]. Se adapta: `t()`, términos vetados, tokens, accesibilidad, presupuesto, tipos generados. Se mejora: nombre legible en lugar de identificador, huecos sin 0, configuración validada por esquema. Fila en `.dev/policy/frontend_importados.csv` por archivo. Nada del *backend*, el nodo ni las migraciones del MVP.

## 6. Riesgos

- Umbrales [SUPUESTO] (disco, CPU, memoria, capturas). Pregunta abierta: ¿valores definitivos?
- La simulación del escenario FE-101 pudo seguir la forma de `Series`; el cliente dibuja solo con `points` y usa `bucket_s` si existe. Probabilidad baja.
- Retención: `node_event` se purga a 30 días (data-model §6), no 90 como dice el análisis del `qa`; la serie queda limitada a 30 días por `node_heartbeat`.
- `queue_depth` y `quarantine_state` no estaban en `Node`: sin ellos FE-51 no se cumple; van en el mismo cambio.
