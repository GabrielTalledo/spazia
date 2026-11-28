---
status: "proposed"
date: 2026-11-27
decision-makers: arquitecto de Spazia
consulted: implementador de assistant, dev-infra, qa
informed: tesista
---

# ADR-0019 · Controles de costo de IA: reserva atómica en PostgreSQL, cuotas por rol independientes de las conversaciones y topes por espacio y plataforma

Fija cómo se garantiza que ninguna pregunta ni narración supere cuotas y presupuestos aunque haya varias réplicas. Toca D-10 (cuotas por rol, tope de 0,70 USD por espacio y mes, aviso al 80 %, interruptor general, reserva previa, entrada < 100 000 *tokens*), INV-15, FE-116, FE-85, RNF-11, CP-33 (X-22) y PV-08 (costo por pregunta ≤ 0,002 USD; tope de gasto de 8 USD). Especificación: SPEC-019 §2.3 y SPEC-020. No cambia el QUÉ: no lleva delta.

## 1. Contexto

El núcleo corre con más de una réplica y el presupuesto real es pequeño (saldo prepagado de AA-07, 100 USD/mes de RNF-11 para toda la plataforma). Un contador en memoria o una comprobación «leer y luego escribir» deja pasar dos preguntas simultáneas sobre el último centavo. El prototipo contaba la cuota sobre los mensajes de la conversación y borrarla la reiniciaba (X-22). Hay que decidir dónde vive la cuenta y cómo se hace atómica antes de que LOTE-F4-02 escriba el bucle.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Contadores en memoria por réplica | Simple y rápido | No es atómico entre réplicas; se pierde al reiniciar; incumple INV-15 |
| B | Leer el gasto y luego insertar con `SELECT … FOR UPDATE` | Atómico | Bloqueos explícitos; fácil de romper al agregar un tope; más idas a la base |
| C | Reserva condicional: `INSERT … ON CONFLICT DO UPDATE … WHERE <cabe> RETURNING` sobre filas de cuota por usuario, espacio y plataforma, todo en una transacción; confirmación con el costo real y barredor de reservas huérfanas | Atómico sin bloqueos explícitos; una regla por fila; la comprobación vive en la sentencia; cuota separada de las conversaciones | Cuatro sentencias por pregunta; un barredor más |
| D | Límite del proveedor (tope de gasto de la cuenta) | Cero código | Solo un tope global; no hay cuota por rol ni por espacio; avisa tarde |
| E | Caché distribuida (Redis) con *scripts* atómicos | Muy rápida | Recurso nuevo con costo y operación; la base ya basta para el volumen esperado |

## 3. Decisión

Opción C, con la cuenta en tablas propias de `assistant` (no en `identity`): `ai_user_quota` (día y mes por usuario, preguntas y USD), `ai_space_budget` (mes por espacio, con `ai_space_cap` para excepciones), `ai_platform_budget` (mes) y `ai_question` (una fila por pregunta con su reserva). La reserva es el peor caso configurado (`max_cost_per_question_usd`, 0,01 USD [SUPUESTO], mayor que el peor caso CALCULADO de ≈ 0,0069 USD con 20 000 *tokens* de entrada y 600 de salida por llamada en 3 pasos); se confirma con el costo real calculado con los precios de D-10 y se libera el sobrante. Ningún modelo se llama si alguna sentencia devuelve 0 filas (429 con el motivo). La cuota del `user` cuenta preguntas (5 por día, 3–10) y no tiene clave foránea a la conversación, así que borrarla no la devuelve. El aviso del 80 % se publica una sola vez por espacio y mes con `UPDATE … WHERE alerted_at IS NULL … RETURNING`. El interruptor general vive en `identity.feature_switch` y se lee con caché de 5 s por réplica. La narración automática (parte diario) solo cuenta contra el espacio y la plataforma; el caché de respuestas por *hash* evita gasto repetido.

## 4. Consecuencias

- **Buenas.** INV-15 se demuestra con una prueba de dos conexiones; la cuota sobrevive al borrado (CP-33); el panel de IA lee las mismas tablas; sin recursos nuevos de nube.
- **Malas.** Una pregunta reservada y abandonada inmoviliza 0,01 USD hasta 5 min (barredor); los presupuestos por rol y los topes de *tokens* son [SUPUESTO] hasta medir en PV-08.
- **Obligaciones.** Migración `assistant/V202611281000__assistant_f4.sql`; `AssistantSettings` ampliado en el contrato; `docs/guide/` de `assistant` con el diagrama de reserva y confirmación; purgas en `spazia_schedule`.

## 5. Mejor argumento en contra

«Reservar el peor caso sobrestima el gasto y puede rechazar preguntas cuando el tope real aún alcanza.» Respuesta: es cierto cerca del tope (como mucho 0,01 USD de holgura por pregunta en curso), pero la alternativa —cobrar después— permite superar el tope, que es lo que INV-15 prohíbe. La holgura es acotada y se libera al confirmar.

## 6. Condición de cambio

Se reabre si PV-08 mide un costo por pregunta que haga la reserva de 0,01 USD insuficiente o diez veces excesiva, si la latencia de la reserva supera 50 ms p95 (MEDIDO en `prod`), o si el volumen exige más de 20 preguntas por segundo. La reabre el arquitecto.

## 7. Verificación

`AiBudgetConcurrencyTest` (dos conexiones, Testcontainers, tope del espacio y presupuesto del rol), `QuotaSurvivesDeleteTest` (X-22), prueba del aviso único al 80 %, barredor de reservas huérfanas; CP-33 en `prod`; pregunta de costo máximo de PV-08.
