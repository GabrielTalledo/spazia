# Módulo `alerting`

**Estado.** Implementado en LOTE-F2-05 (reglas, evaluación, ciclo de vida, vista consultable y eventos). En F3 la entrega por bandeja y correo la hace `notification` (LOTE-F3-04) y se suma la alarma local por regla (LOTE-F3-05). El *webhook* de salida de alertas abiertas y cerradas lo entrega `integration` desde LOTE-F4-05 (ver [`integration.md`](integration.md), con su límite abierto de reenvío).

## 1. Responsabilidad
Reglas, evaluación y ciclo de vida de las alertas. Fuente: 03 §6. Qué no hace: no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
API pública: el evento `AlertChanged` y, desde LOTE-F4-02, la interfaz con nombre `alerting :: query` ([`AlertQuery`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/alerting/api/query/AlertQuery.java)): alertas de un espacio por rango y estado opcional para la herramienta T-13 del asistente, que aplica la autorización; el resto está en `alerting/internal/`. Desde CAMBIO-022, `AlertQuery.lowestAboveThresholds` entrega a `reporting` el menor umbral de las reglas activas «por encima» de cada variable, solo para ofrecerlo como umbral del análisis. Dependencias permitidas, declaradas con `@ApplicationModule(allowedDependencies = …)`: `shared`, `shared :: web`, `space`, `audit`, `telemetry`, `occupancy`, `devices`. La prueba de módulos (CP-03) falla ante una dependencia fuera de esa lista, un ciclo o un acceso a `internal` ajeno.

## 3. Tablas
`alert`, `alert_rule` y `recipient_rule` (destinatarios por rol o por persona y silencio activable, `V202611261300`; la lee `notification`). F3 añade el índice `ix_alert_space_opened (space_id, opened_at)` (`V202611271401`) para los indicadores y la exportación por espacio.

## 4. Eventos
Ver §4 de F2: publica `AlertChanged` y consume `ThresholdCrossed`.

## 5. Invariantes que protege
Ciclo de vida de la alerta (abre, reconoce, cierra), un episodio abierto por regla (`uq_alert_open_rule`) y reacción a eventos sin leer tablas ajenas (INV-11).

## 6. Pruebas
`AlertLifecycleTest` (transiciones puras), `LocalAlarmListenerTest` y `ModuleBoundariesTest` (CP-03).

## 7. Decisiones
D-02 (monolito modular), RNF-22 (fronteras verificadas); 03 §6. Dibujo de las dependencias: `docs/architecture/c4-components.md`.

## 4. F2 · Reglas, evaluación y ciclo de vida
**Qué hace.** `RuleController` administra las reglas por espacio (`RuleValidator` comprueba variable, umbral y permanencia contra el catálogo). `AlertEngine` evalúa cada espacio con una consulta por *tick* y con el evento `ThresholdCrossed` de `devices`; `AlertLifecycle` es una función pura del estado, la señal y el reloj: abierta, reconocida, en cierre y cerrada (RF-12, INV-11, X-11). Una entrada nueva durante el cierre reabre el mismo episodio y la permanencia de salida corre con el reloj aunque no lleguen datos, de modo que ninguna alerta queda pegada.
**Por qué.** Separar la regla pura del almacenamiento (`AlertStore`, `AlertTransitions`) permite probar las transiciones sin base y defender que el episodio es único (`uq_alert_open_rule`, índice único parcial ya existente).
**Eventos.** Publica `AlertChanged` (`opened`, `acknowledged`, `escalated`, `closing`, `reopened`, `silenced`, `closed`) con la marca `quiet` para el silencio nocturno (INV-10, DLT-015). Consume `ThresholdCrossed`.
**Tablas.** `alert`, `alert_rule`; migración `V202611261200__alert_rule_occupancy_ratio.sql`: columna `occupancy_ratio` (condición combinada con ocupación, DLT-007; nula = regla ambiental) e índice parcial `ix_alert_rule_enabled`.
**Decisión.** La alerta siempre queda registrada y visible aunque esté silenciada; el silencio solo evita el aviso externo.

## 5. F3 · Alarma local por regla (LOTE-F3-05, SPEC-017 R8–R9)
**Qué hace.** `alert_rule.local_alarm` (`none`, `display`, `display_sound`; OpenAPI 1.7.0, `V202611261420__alert_rule_local_alarm.sql`) decide si la alerta avisa en el nodo. `LocalAlarmListener` escucha `AlertChanged` tras confirmar la transacción (`@ApplicationModuleListener`, registro de publicaciones): `opened` llama a `LocalAlarms.raise` de `devices` (severidad low→info, medium→warning, high→critical; texto en español sin identificadores) y `closed` a `LocalAlarms.clear`.
**Por qué.** El oyente vive en `alerting` porque `alerting` ya depende de `devices`; ponerlo en `devices` crearía un ciclo. La idempotencia por episodio la garantiza `devices` (`uq_command_system_origin`), así que la reentrega del evento no duplica órdenes.
**Prueba.** `LocalAlarmListenerTest`.

## F4 · Reglas de destinatarios completas (LOTE-F4-08, FE-108, RF-13)
**Qué cambió.** La API de reglas de destinatarios lee y guarda las dos columnas que `recipient_rule` ya tenía (`V202611261300`) y no se usaban: `target_user_id` (aviso a una persona concreta con ese rol) y `quiet_enabled` (silencio nocturno activable). Al crear una regla sin horario silencioso, `RuleController` aplica 22:00 a 07:00, porque las columnas son `NOT NULL` y un nulo explícito no toma el valor por omisión de la base (DLT-015). `RuleValidator` exige `HH:MM` en ambos extremos y un UUID válido en la persona.
**Elegibilidad.** `RuleStore.eligiblePerson` comprueba que la persona tenga ese rol, no esté deshabilitada y tenga acceso al espacio (o sea `admin`), con el mismo criterio con que `notification` la resuelve; si no, responde 400 sobre `target_user_id`. Solo se comprueba al crear o al cambiar la persona o el rol, para que siga siendo posible apagar una regla cuya persona ya perdió el acceso. Lee `app_user` y `space_assignment` en solo consulta (deuda declarada en SPEC-016 §5).
**Prueba.** [`RecipientRuleApiIT`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/alerting/internal/RecipientRuleApiIT.java): horario silencioso opcional y regla dirigida a una persona.

## Preguntas de defensa
1. **¿Cómo se evita una alerta por cada lectura?** Un episodio abierto por regla (índice único parcial) y permanencia de entrada y de salida; ver `AlertLifecycle`.
2. **¿Qué pasa si el nodo deja de enviar datos con la alerta abierta?** El reloj cierra la alerta tras la permanencia de salida; no depende de que lleguen lecturas.
3. **¿Por qué un `backfill` no abre alertas?** `ThresholdCrossed` solo se publica con envío en vivo (R15).
4. **¿Por qué el asistente no lee la tabla `alert`?** Porque `alerting` publica `AlertQuery` como interfaz con nombre; `assistant` solo puede depender de `alerting :: query` y CP-03 rechaza cualquier acceso a `internal`.
5. **¿Por qué no se revalida la persona al apagar una regla?** Porque pudo perder el acceso después de crearla; exigir que siga siendo elegible impediría desactivar la regla. Solo se valida cuando cambia la persona o el rol. Ver [`RuleController`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/alerting/internal/RuleController.java).

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/alerting/`.

## F5 · Reglas desde plantilla (LOTE-F5-07, SPEC-030 R6, FE-81)
[`TemplateRuleCopier`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/alerting/internal/TemplateRuleCopier.java) escucha `space.SpaceCreatedFromTemplate` en la transacción del alta y convierte cada regla del perfil («mayor que» o «menor que» un umbral durante N minutos) en una regla `above` o `below` del espacio, sin histéresis y con escalamiento de 30 min; la valida con `RuleValidator` y la audita (`alert_rule.created`, `source=template`). Una regla inválida revierte el alta. Prueba: `SpaceTemplateFlowTest` (en `space`).

## CAMBIO-019 · Procedimiento de respuesta por regla (mejora 1)
**Justificación.** Una alerta que no dice qué hacer depende de la memoria de quien la recibe. Cada regla admite, de forma opcional, los pasos de respuesta (`response_steps`, hasta 600 caracteres, uno por línea) y la consecuencia de no actuar (`consequence`, hasta 200).
**Marcos y fuentes.** ANSI/ISA-18.2-2016, racionalización: causa, consecuencia y acción (https://webstore.ansi.org/standards/isa/ansiisa182016; vigencia de la edición [NO VERIFICADO]). IEC 62682:2022 y EEMUA 191 [NO VERIFICADO: texto y edición no consultados]. Noción de *playbook*: Google, *Site Reliability Engineering*, cap. 12 (https://sre.google/sre-book/effective-troubleshooting/).
**Técnicas y tecnologías.** Migración aditiva `V202611302100__alert_rule_response.sql` con restricciones `CHECK`; validación en `RuleValidator`; Spring Boot, PostgreSQL y React.
**Tablas, eventos e invariantes.** Dos columnas en `alert_rule`; sin eventos nuevos. La alerta lee el procedimiento vigente de su regla (no se copia en `alert`), y `notification` y el asistente lo obtienen por `alerting :: query` (INV-11).
**Indicadores.** IND-20 e IND-21: se espera menor tiempo de respuesta, ESTIMADO [NO VERIFICADO]; su cálculo no cambia.

```mermaid
flowchart LR
  A[Operador edita la regla] --> B[Validación y guardado]
  B --> C[Se abre una alerta]
  C --> D[Consulta del procedimiento]
  D --> E[Detalle, correo, Telegram y asistente]
```

**Configuración.** Alertas > Reglas > editar > «Procedimiento de respuesta (opcional)»: escribir «Qué hacer» (un paso por línea) y «Si no se atiende», y guardar.

## CAMBIO-019 · Simulador de reglas (mejora 9)
**Justificación.** Permite evaluar un umbral antes de activarlo: cuántas alarmas habría disparado en los últimos 7 días, cuándo y cuánto habrían durado.
**Marcos y fuentes.** Etapas de racionalización y evaluación de ANSI/ISA-18.2-2016 (URL anterior). Referencia de producto: Grafana Alerting (https://grafana.com/docs/grafana/latest/alerting/; estado de su vista previa de reglas [NO VERIFICADO]).
**Técnicas y tecnologías.** Reproducción pura, minuto a minuto, sobre la telemetría guardada ([`RuleSimulator`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/alerting/internal/RuleSimulator.java)) con la misma decisión del motor (`RuleSignals.decide` y `AlertLifecycle`). `POST /api/v1/spaces/{space_id}/alert-rules/simulate`, 10 pruebas por minuto y persona.
**Tablas, eventos e invariantes.** Solo lee `ReadingsView.minutes`; no guarda, no publica eventos ni envía órdenes. Invariante: simulador y motor deciden igual (`RuleSimulatorTest`).
**Indicadores.** IND-19 e IND-21: ayuda a ajustar reglas, ESTIMADO [NO VERIFICADO]; las cifras de la simulación son CALCULADO sobre datos guardados.
**Límites.** No reproduce el cruce adelantado del nodo (una regla sin permanencia puede abrir antes en la operación real); las reglas que combinan ocupación o no se basan en una variable responden «no disponible»; se listan hasta 100 episodios (los últimos) y los totales cubren todo el periodo.

```mermaid
flowchart LR
  A[Regla en el editor] --> B[Validar]
  B --> C[Leer 7 días de minutos]
  C --> D[Decisión y ciclo de vida por minuto]
  D --> E[Cantidad, duración y episodios]
```

**Configuración.** Ninguna. Alertas > Reglas > nueva o editar > «Probar con los últimos 7 días».

## CAMBIO-019 · Corrección del motor: ventana de permanencia
El motor leía una ventana fija de 6 min y la permanencia se mide dentro de lo leído: una regla con permanencia mayor de 6 min no abría. Ahora [`RuleSignals.lookback`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/alerting/internal/RuleSignals.java) lee el mayor entre 6 min y la permanencia más 3 min, con la misma función en motor y simulador. Prueba: `RuleSimulatorTest`, con un caso de 600 s (MEDIDO: 2 de 2 en verde, equipo local). Costo CALCULADO: una consulta por clave con una fila por minuto de la ventana (13 con 10 min de permanencia) en cada evaluación. Límite abierto: la permanencia no tiene máximo en el contrato ni en el validador.

## Preguntas de defensa · CAMBIO-019
1. **¿Por qué el procedimiento no se copia en la alerta?** Para que quien atiende lea la instrucción vigente; a cambio, no queda historial de la instrucción que existía al abrirse. Ver [`AlertQuery`](../../../backend/src/main/java/pe/edu/pucp/tesis/spazia/alerting/api/query/AlertQuery.java).
2. **¿Cómo se sabe que el simulador dice lo mismo que el motor?** Comparten la función de decisión y el ciclo de vida, y una prueba contrasta ambos sobre la misma serie ([`RuleSimulatorTest`](../../../backend/src/test/java/pe/edu/pucp/tesis/spazia/alerting/internal/RuleSimulatorTest.java)).
3. **¿El simulador predice el futuro?** No. Responde qué habría pasado con los datos guardados.
4. **¿Qué defecto salió a la luz al construirlo?** La ventana fija de 6 min, que impedía abrir reglas de permanencia larga; se corrigió en el motor.
