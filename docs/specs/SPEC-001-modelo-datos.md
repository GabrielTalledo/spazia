# SPEC-001 · Modelo de datos fundacional: 47 tablas, claves, índices, particiones y retención

| Campo | Valor |
|---|---|
| **Fase** | F0 (diseño); la migración inicial se aplica en F1 |
| **Estado** | borrador |
| **FE** | FE-61 (auditoría de solo inserción), FE-80, FE-81, FE-82 (espacio y variables), FE-94 (inventario para ARCO); el resto de FE con datos se apoya en este esquema |
| **RF** | RF-06 (telemetría consultable 30 días), RF-12 (estados de la alerta) |
| **RNF** | RNF-14 (retención y respaldo), RNF-20 (correlación en registros) |
| **D** | D-04, D-05 (vocabulario de `node_event.kind`), D-07, D-09, D-10, D-11, D-16, D-18, D-22, D-23, D-24, D-25 |
| **INV** | INV-02, INV-03, INV-06 (`ck_node_thing_name`), INV-08, INV-10, INV-18 |
| **PV/CP** | CP-04 (agregados, INV-18 según DLT-013); PV-05 (restauración del volcado); PV-07 (b) (caso de `thing_name`); prueba de esquema de F1 |
| **SD** | SD-04, SD-07, SD-09; SD-11 (`allowed_email`, solo como tabla prevista de data-model §9) |
| **Deltas activos** | DLT-007, DLT-008, DLT-013, DLT-015, DLT-016, DLT-019, DLT-020 (aceptados); propuestos: DLT-023 (AP-06 con `DO UPDATE` condicional), DLT-024 (AP-19 a AP-30), DLT-025 (`node_event` y tablas de bajo volumen sin particionar), DLT-027 (`allowed_email` de data-model §9) |
| **Fuentes leídas íntegras** | 03 §1; 03 §4 (D-04: capas, ER, AP-01 a AP-18, respaldos); 03 D-11 y D-18; 03 §8 (datos personales); SD-07 en `SUPLEMENTOS_DOC.md`; 02 RF-06, RF-12, RNF-14, RNF-20, FE-61, FE-94; DLT-007 a DLT-020; CFL-021, CFL-024; 03 D-05 (sobre y `threshold_crossed`); 06 §3 (módulos); 02 §5.6 (FE-38); SD-11; DLT-027 |

Marcas: [SUPUESTO] sin respaldo del diseño (paso N: origen, según «Método de las decisiones de detalle»); «Pregunta abierta:» para el responsable del producto. Las cifras de volumen son ESTIMADAS; las de retención efectiva, CALCULADAS. El detalle columna por columna está en [docs/architecture/data-model.md](../architecture/data-model.md), que esta especificación cita y no repite.

## 1. Requisitos

**Historias por rol.**
- Como `user`, quiero que mis reservas nunca choquen con un cierre ni con otra reserva, para confiar en la confirmación.
- Como `operator`, quiero ver el estado actual y las series de mis espacios con respuesta inmediata, para decidir sin esperar.
- Como `admin`, quiero saber qué dato personal se guarda, dónde y cuánto tiempo, para responder un pedido ARCO.
- Como `admin`, quiero un registro de auditoría que nadie pueda alterar, para responder por cada acción.

**Requisitos.**
- **R1.** Cuando se crea el esquema, el sistema debe contener las 35 tablas del ER de 03 D-04 y las 12 de SD-07, cada una con dueño en uno de los 16 módulos.
- **R2.** Cuando una tabla operativa pertenece a un espacio, el sistema debe exigir `space_id` NOT NULL y validar su estado con CHECK (X-03).
- **R3.** Cuando una fila hija referencia un objeto de su espacio, el sistema debe usar una FK compuesta `(space_id, id)` (D-11), también cuando la referencia es opcional.
- **R4.** Cuando llega un mensaje `event` o `ack` repetido de un nodo, el sistema debe rechazar el duplicado por `UNIQUE (node_id, msg_id)` (INV-02).
- **R5.** Cuando llega una lectura o un conteo repetido, el sistema debe insertarlo de forma idempotente por su clave natural, y una fila con reloj desfasado (`ts_skewed`) nunca debe desplazar a una correcta, pero sí ser reemplazada por ella (AP-06, X-01).
- **R6.** Cuando se crea o reemplaza una fila de minuto, el sistema debe recalcular sus agregados desde el minuto, de modo que coincidan con su recálculo (PD-16, INV-18).
- **R7.** Cuando se intenta registrar una franja de calendario activa que se solapa con otra del mismo espacio, el sistema debe rechazarla (EXCLUDE) y responder 409.
- **R8.** Cuando se asigna un nodo, el sistema debe impedir que un nodo esté en dos espacios o un espacio tenga dos nodos en el mismo instante (dos EXCLUDE).
- **R9.** Cuando una tabla particionada envejece, el sistema debe borrar particiones enteras según la retención de su capa, sin borrar filas sueltas (D-18, R-47); cuando una tabla de bajo volumen no particionada (excepción declarada en data-model §5) envejece, el planificador debe purgarla por lotes de 1000 filas como máximo.
- **R10.** Cuando se consulta por un patrón de acceso AP-01 a AP-30, el sistema debe resolverlo con la clave o el índice declarado, y ningún índice debe existir sin su AP o invariante.
- **R11.** Cuando se intenta modificar, borrar o truncar filas de `audit_log`, la base debe rechazar la operación; la aplicación debe registrar en `app_log` el intento que ella origina, y el registro del motor debe dejar constancia de todo intento (FE-61, DLT-019).
- **R12.** Cuando se guarda un dato personal, el sistema debe tenerlo en el inventario de RS-04 con su finalidad, retención y quién accede.
- **R13.** Cuando una columna admite nulo, el sistema debe justificarlo como «sin dato» (INV-03), «todavía no ocurrió», «no aplica» o «diagnóstico»; un valor ausente nunca se guarda como 0.
- **R14.** Cuando se consulta el estado actual, el sistema debe leer `space_state`, que solo avanza con un `ts` más nuevo.
- **R15.** Cuando una orden cambia de estado, el sistema debe impedir que retroceda y debe guardar su vencimiento según la clase (INV-08, DLT-016); cuando vence `expires_at` en un estado no terminal (`created`, `sent`, `received` o `executing`), el sistema debe marcarla `expired`.
- **R16.** Cuando una notificación o una entrega de webhook se encola, el sistema debe guardarla en su *outbox* con unicidad por destinatario o evento, estado `pending_budget` cuando se agote el presupuesto y como máximo 3 reintentos (INV-10, D-16, DLT-015, SD-09); cuando una alerta escala, el sistema debe notificar solo los pares (destinatario, canal) que aún no recibieron esa alerta.
- **R17.** Cuando se registra o modifica un nodo, la base debe exigir `thing_name = node_id::text` (`ck_node_thing_name`), de modo que el nombre del *Thing* que usa la política IoT coincide con el segmento `{node_id}` del tópico y del *Shadow* (INV-06, 03 §1; AUD-F0-21).

**Criterios de aceptación.**
- **R1.** Dado `data-model.md`, cuando se ejecuta el control de cobertura de los maestros, entonces informa «ER/AP sin tabla o índice: 0», y la tabla de dueños suma 47.
- **R2.** Dado el esquema migrado en F1, cuando la prueba de esquema consulta `information_schema.columns`, entonces toda columna `space_id` de una tabla operativa es NOT NULL salvo las tres excepciones de data-model §6, y toda columna `status`/`state` tiene un CHECK.
- **R3.** Dado un espacio A y objetos del espacio B, cuando se inserta en A una fila que apunta a un objeto de B por cualquiera de las FK compuestas de data-model (hacia `zone`, `space_variable`, `calendar_slot`, `alert_rule`, `alert`, `recipient_rule`, `closure` y `webhook`), entonces la base la rechaza por FK; la prueba recorre las FK compuestas del catálogo (`pg_constraint`) y exige que coincidan con las del documento.
- **R4.** Dado un `event` ya guardado, cuando se inserta otro con el mismo `(node_id, msg_id)`, entonces no se crea una segunda fila.
- **R5.** Dada una fila correcta de minuto, cuando llega otra con `ts_skewed = true` y la misma clave, entonces la correcta permanece; y dada una fila marcada, cuando llega la correcta, entonces la reemplaza. Con 5 reenvíos del mismo mensaje hay 0 duplicados.
- **R6.** Dado un día de minutos, cuando se recalcula la hora y el día desde el minuto, entonces coinciden con los agregados guardados (CP-04).
- **R7.** Dadas 20 solicitudes simultáneas por la misma franja, cuando se procesan, entonces existe exactamente una franja activa y las demás reciben 409; un cierre sobre una reserva activa también recibe 409.
- **R8.** Dado un nodo asignado con periodo abierto, cuando se intenta asignarlo a otro espacio con rango solapado, entonces la base lo rechaza.
- **R9.** Dada cada tabla particionada con particiones creadas desde «retención + 3 intervalos» atrás y filas en todas ellas, cuando se ejecuta `partman.run_maintenance()`, entonces: (a) ninguna partición restante tiene su límite superior anterior a `now() − retención`; (b) se conservan como máximo «retención + 1 intervalo» de datos (≤ 120 días con partición mensual y 90 días de retención; ≤ 31 días en `app_log`); (c) existen al menos `premake` particiones futuras (3 mensuales, 7 diarias, 1 anual); (d) ninguna sentencia `DELETE` se ejecutó sobre la tabla. Dada cada tabla de purga por lotes con filas a ambos lados de su retención, cuando corre la tarea de purga, entonces quedan 0 filas más viejas que la retención, ninguna fila dentro de la retención se borra y ningún lote supera 1000 filas.
- **R10.** Dado un juego sintético de volumen fijo (31 días de minutos de 1 espacio con 8 variables: 357 120 filas de `reading_minute`, CALCULADO; al menos 10⁴ filas en cada otra tabla con AP, con 95 % de filas en estado final en las tablas con índice parcial), con `ANALYZE` hecho y la configuración por defecto del planificador, cuando se ejecuta `EXPLAIN (FORMAT JSON)` de la consulta de cada AP, entonces el plan usa el índice o la PK que declara data-model §4 (nombre del índice en el nodo de acceso) y, en tablas particionadas, recorre solo las particiones del rango pedido (≤ 2 para AP-03 sobre 48 h). Además, todo índice de `pg_indexes` del esquema figura por su nombre en data-model y todo índice del documento existe en el catálogo.
- **R11.** Dada una fila de `audit_log`: (a) cuando la aplicación (`spazia_app`) ejecuta `UPDATE`, `DELETE` o `TRUNCATE`, entonces falla con SQLSTATE 42501 y aparece una línea `error` del módulo `audit` en `app_log` con el mismo `correlation_id`; (b) cuando el dueño ejecuta `UPDATE`, `DELETE` o `TRUNCATE` sobre la tabla padre, entonces el guardián la rechaza con 42501 y el registro del motor contiene la sentencia fallida; (c) `spazia_app` no tiene `UPDATE`, `DELETE`, `TRUNCATE`, `REFERENCES` ni `TRIGGER` sobre `audit_log` (`has_table_privilege`) ni es dueño de sus particiones; (d) el control de la CI rechaza una migración de prueba que contenga `DELETE FROM audit_log`.
- **R12.** Dado el inventario de data-model §7, cuando se compara con las columnas de las tablas, entonces toda columna con dato personal tiene fila en el inventario.
- **R13.** Dado un conteo `skipped`, cuando se guarda, entonces `count` es nulo; y un conteo con `count` nulo y calidad `ok` es rechazado por CHECK.
- **R14.** Dado `space_state` con `ts` T, cuando llega un valor con `ts` < T, entonces no cambia.
- **R15.** Dada una orden `succeeded`, cuando llega un acuse `received`, entonces el estado sigue `succeeded`; una orden interactiva tiene `expires_at` = creación + 60 s y una de mantenimiento, + 300 s; dadas órdenes en `created`, `sent`, `received` y `executing` con `expires_at` vencido, cuando corre el barrido (AP-26), entonces las cuatro quedan `expired`, y un acuse `succeeded` posterior se guarda en `node_event` sin cambiar el estado.
- **R16.** Dada una alerta notificada a un destinatario por correo, cuando se intenta encolar otra notificación de esa alerta, destinatario y canal, entonces la base la rechaza; dada una alerta sin reconocer notificada a un `operator` por la plataforma, cuando vence `escalation_minutes` y las reglas de escalamiento apuntan a `admin` por la plataforma y a `operator` por correo, entonces se crean exactamente esas dos notificaciones con `stage = 'escalation'` y ninguna repetida.
- **R17.** Dado un nodo, cuando se inserta o actualiza con `thing_name` distinto de `node_id::text`, entonces la base lo rechaza con SQLSTATE 23514 (`ck_node_thing_name`); la prueba de esquema de F1 lo ejecuta y PV-07 (b) lo incluye como caso. El SQL de las migraciones y su aplicación (F1, con la prueba de esquema); los esquemas de mensajes y la API (SPEC-002, LOTE-F0-03); la API pública de cada módulo, los eventos y la matriz de roles (SPEC-003, LOTE-F0-04); las tablas que agregan las fases (data-model §9), que especifica cada fase; entre ellas `survey` y `survey_response` de FE-38, en `notification` porque 06 §3 prevalece, y `allowed_email` de SD-11 en `identity` (F2), que depende de DLT-027 (propuesto).

## 2. Diseño

- **Contratos.** No crea ni cambia contratos de `contracts/`. Fija los nombres y claves que usará SPEC-002: `msg_id uuid`, `node_id` deducido del tópico, `ts`, `sent_at`, `config_version`, `traceparent`, y los estados de `command` y del acuse. `node_event.kind` usa el mismo vocabulario que `code` de `event.v1`: los códigos de 02 §8.3 y `threshold_crossed` (03 D-05).
- **Módulos.** Dueño de cada tabla y orden topológico en data-model §8; una FK solo apunta a un módulo anterior; la referencia inversa es lógica. Es el insumo de LOTE-F0-04 (`modules.md`).
- **Datos y migraciones.** Herramienta y nomenclatura en ADR-0002: una migración inicial limpia por módulo `V1_<nn>__<module>_init.sql` (SD-07), luego aditivas. Las tablas particionadas se crean en su migración con `partman.create_parent` y su retención en `partman.part_config`. Semillas solo con catálogos técnicos (`variable_catalog`) y el administrador semilla de D-09. Dos roles de base: `spazia_owner` (migraciones y `pg_partman`) y `spazia_app` (aplicación, sin DDL ni `TRUNCATE`; solo `SELECT, INSERT` en `audit_log`), detallados en data-model §1.
- **Eventos.** `NOTIFY` con carga `{space_id, kind}` tras actualizar `space_state` o `alert` (< 8000 B); el registro de publicación de eventos del marco persiste los eventos internos.
- **Seguridad por rol y espacio.** La pertenencia la impone la FK compuesta; el acceso, el servidor con `space_assignment` (AP-15). Secretos (TOTP, webhook) cifrados; claves de API y sesiones como hash. `admin` no lee conversaciones ajenas. `audit_log` de solo inserción. RLS activable más adelante.
- **Observabilidad.** `app_log` con `correlation_id`, `msg_id` y `traceparent` (RNF-20, DLT-020); `ingested_at` permite medir la edad del dato (IND-23); `ts_skewed` cuenta relojes desfasados.

## 3. Tareas

| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Columnas, tipos, nulos y dueño de las 35 tablas del ER | R1, R2, R13 | control de cobertura de maestros: «ER/AP sin tabla o índice: 0» |
| T2 | Columnas de las 12 tablas de SD-07 y AP-19 a AP-30 | R1, R10 | revisión del `qa`: 47 encabezados y 12 AP nuevos con índice; en F1, `EXPLAIN` sobre el juego sintético de R10 |
| T3 | FK compuestas, UNIQUE de idempotencia, EXCLUDE y `ck_node_thing_name` | R3, R4, R5, R7, R8, R16, R17 | revisión del `qa`; prueba de esquema y de concurrencia en F1 |
| T4 | Agregados, monotonía de `space_state` y de `command` | R6, R14, R15 | CP-04 en F1 (recálculo = guardado) |
| T5 | Particiones, retención y excepciones de purga | R9 | prueba de mantenimiento de particiones y de purga por lotes en F1 |
| T6 | Roles de base y guardián de `audit_log` | R11 | prueba de rechazo de UPDATE, DELETE y TRUNCATE y de privilegios en F1 |
| T7 | Inventario de datos personales y columnas nulas | R12, R13 | revisión del `qa` contra data-model §6 y §7 |
| T8 | ADR-0002 y guía `database.md` | R1, R9 | revisión del `qa` |

## 4. Verificación

- **Comandos.** En F0: la comprobación de cobertura de los maestros (herramienta de la fábrica; sin destino ni tabla faltante). En F1: las pruebas de esquema del núcleo sobre la base con datos semilla (la CI aplica todas las migraciones, ADR-0002) y `EXPLAIN` de cada AP.
- **Resultado esperado.** F0: «sin destino: 0» y «ER/AP sin tabla o índice: 0». F1: las pruebas de R2 a R17 en verde.
- **Filas de evidencia previstas.** EV de F1 para: 0 duplicados con 5 reenvíos (R4, R5); una sola franja con 20 solicitudes simultáneas (R7); agregados iguales a su recálculo (R6, CP-04); latencia de AP-01 y AP-04 frente a la consulta sobre crudos (MEDIDO en F1); restauración del volcado con conteos iguales (PV-05, DLT-013).
- **Capturas previstas.** Ninguna: la especificación no tiene vista.

## 5. Antecedente en el prototipo

Se consultaron en solo lectura las lecciones y defectos del prototipo; no se copia código, SQL ni migraciones.
- Reservas y bloqueos vivían en tablas separadas y un cierre podía cruzarse con una reserva: aquí `calendar_slot` es la franja única con un EXCLUDE.
- X-03: `space_id` admitía nulo y `status` no tenía CHECK, con lo que la exclusión se eludía: aquí ambos son obligatorios.
- X-01: una fila desfasada desplazaba a la correcta: aquí la regla `ts_skewed` en el `ON CONFLICT`.
- Medido allí (MEDIDO en el prototipo, no en Spazia): 20 solicitudes simultáneas produjeron una reserva; 0 duplicados con 5 reenvíos; consultas sobre agregados de 0,34–0,40 ms frente a 8,9–10 ms sobre crudos. Se repiten como criterios de F1.

## 6. Riesgos

| Riesgo | Prob. | Impacto | Mitigación |
|---|---|---|---|
| `node_event` sin particionar crece más de lo previsto | baja | medio | volumen ESTIMADO < 10⁴ filas/día; purga por lotes; si se supera, delta para particionar con unicidad que incluya `sent_at` |
| La FK compuesta en tablas particionadas encarece la inserción | media | medio | medir en PV-03 (F1); quitar la FK solo con ADR y prueba equivalente |
| El guardián de `audit_log` contradice «sin disparadores» de D-11 | baja | bajo | D-11 se refiere a la lógica de negocio (plantillas); el guardián es un control de integridad exigido por DLT-019 |
| Retención efectiva de hasta 120 días con partición mensual (2 a 3 años en las tablas por hora) | alta | bajo | CALCULADO; «retención + 1 intervalo» es el criterio de R9 |
| AP-06 con `DO UPDATE`, AP-19 a AP-30 y `node_event` sin particionar divergen de 03 D-04 | — | bajo | DLT-023, DLT-024 y DLT-025 (propuestos); los acepta el tesista |
| El dueño puede truncar o borrar una partición concreta de `audit_log` | baja | alto | solo las migraciones y `pg_partman` usan `spazia_owner`; control de la CI sobre las migraciones; el registro del motor deja constancia |
| Volúmenes ESTIMADOS | media | medio | se miden en PV-03 y se ajustan índices BRIN [POR MEDIR] |

[SUPUESTO] lista de tipos de espacio; estados de `reservation`; purga por lotes de las tablas de bajo volumen; retención de `command`, `notification`, `task_run`, `webhook_delivery` y `report`; `rate_bucket` como `UNLOGGED`; ciclo de 60 s de AP-25; escritura de `last_seen_at` de sesión una vez por minuto; `ai_call.space_id` obligatorio (toda pregunta se hace en el contexto de un espacio); nombres de las tablas de las fases (paso de cada uno: «Método de las decisiones de detalle»).

- Pregunta abierta: retención de reservas (12 meses propuestos), de conversaciones (30 días propuestos) y plazo para anonimizar cuentas inactivas (⟦COMPLETAR⟧ en el diseño). No bloquea: los valores propuestos rigen hasta la respuesta.
- Pregunta abierta: tope diario de correo (DLT-015 ⟦COMPLETAR⟧); no cambia el esquema, solo el valor de configuración.

## Método de las decisiones de detalle (AUD-F0-09)

Cada [SUPUESTO] de esta SPEC cita su paso de `procesos/diseno_detalle.md`: paso 1 = el maestro; paso 2 = documentación oficial con «Decisión:»; paso 3 = ADR o DLT; paso 4 = nunca contra una D-##. Solo anota; no cambia el fondo. El detalle por tabla está en `docs/architecture/data-model.md` (sección «Método de las decisiones de detalle»).

- Lista de tipos de espacio · pasos 1 y 2. Decisión: lista cerrada con `other`. Motivo: nace de las plantillas de FE-81 y el `CHECK` es lo idiomático en PostgreSQL. (pasos 1 y 2: 02 FE-81; documentación de PostgreSQL, restricciones `CHECK`)
- Estados de `reservation` · pasos 1 y 2. Decisión: cinco estados finitos. Motivo: derivan del flujo de reservas y de FE-22. (pasos 1 y 2: 02 FE-22; `CHECK` de PostgreSQL)
- Purga por lotes de las tablas de bajo volumen · paso 2. Decisión: procedimiento por tabla con `COMMIT` por lote. Motivo: evita transacciones largas. (paso 2: documentación de PostgreSQL, `COMMIT` en procedimientos; lotes de 1000 adoptados en DLT-025, aceptado, paso 3)
- Retención de `command`, `notification`, `task_run`, `webhook_delivery` y `report` · paso 2. Decisión: valores propuestos hasta la respuesta del tesista. Motivo: acotan el crecimiento sin cambiar el esquema. (paso 2 declarado; plazos adoptados por referencia a data-model §5 en DLT-025, aceptado, paso 3)
- `rate_bucket` como `UNLOGGED` · paso 2. Decisión: tabla sin registro anticipado. Motivo: son datos descartables; perderlos solo reinicia los cupos. (paso 2: documentación de PostgreSQL, `CREATE TABLE … UNLOGGED`)
- Ciclo de 60 s de AP-25 · paso 2. Decisión: 60 s. Motivo: coincide con el periodo de agregación y evita sondeos más frecuentes. [NO VERIFICADO contra el maestro: confirmar el vínculo con el periodo de AP-25] (paso 3: AP-25 nace en DLT-024, aceptado; [SUPUESTO sin fuente] para los 60 s: data-model §4 registra hoy un barrido de 30 s, LOTE-F1-06)
- `last_seen_at` una vez por minuto · paso 2. Decisión: escritura espaciada. Motivo: evita una escritura por petición. (paso 2 declarado, sin documento oficial citado: [SUPUESTO sin fuente])
- `ai_call.space_id` obligatorio · paso 1. Decisión: toda pregunta se hace en el contexto de un espacio. Motivo: el aislamiento por espacio (INV-02) y el presupuesto del asistente por espacio. (paso 1: 03 D-11 e INV-05, alcance por espacio; 03 D-10 e INV-15, tope de IA por espacio)
- Nombres de las tablas de las fases · paso 3. Decisión: migraciones aditivas por módulo. Motivo: DLT-023 a DLT-025 (propuestos). (paso 3: DLT-023 a DLT-025, aceptados el 2026-11-25, AA-21)
