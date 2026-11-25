---
status: "proposed"
date: 2026-11-25
decision-makers: arquitecto del proyecto; acepta el orquestador antes de LOTE-F1-04
consulted: responsable del núcleo
informed: responsables de infraestructura y de calidad
---

# ADR-0004 · Cliente de la cola de ingesta y circuito ante fallas de dependencias

Registra con qué piezas el módulo `devices` lee la cola estándar de ingesta y suspende el sondeo cuando falla la base. Toca D-05, D-02, DLT-026 (SPI `NodeMessageHandler`), INV-01, INV-02, RF-03 y RNF-06; implementa SPEC-006 R11 y R14. No cambia el QUÉ: no requiere delta. Sin evidencia medida todavía.

## 1. Contexto

- D-05 (paso 1 del método) fija sondeo largo de 20 s, lotes de 10, visibilidad de 60 s, `maxReceiveCount` 5, cola de fallidos de 14 días y un circuito que suspende el sondeo si falla una dependencia; el mensaje solo se borra tras confirmar la transacción (INV-01).
- `backend/pom.xml` no tiene aún cliente de la nube ni biblioteca de resiliencia.
- Si no se decide, LOTE-F1-04 elegiría la pieza al implementar, sin registro ni condición de cambio.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Cliente oficial de SQS del SDK de AWS para Java 2.x con bucle de sondeo propio en un hilo virtual, más el circuito de Resilience4j | Control explícito de borrar tras el *commit*; parámetros de D-05 visibles en código; circuito probado con estados y métricas | Dos dependencias; el bucle es código propio que hay que probar |
| B | Contenedor de escucha de Spring Cloud AWS (`@SqsListener`) | Menos código | Confirmación y reintentos implícitos; más difícil de explicar y de alinear con D-05; dependencia de un proyecto comunitario con su propio ciclo |
| C | Circuito propio (contador de fallas y espera) con el cliente de A | Sin dependencia extra | Reinventa estados semiabiertos y métricas; más superficie de error |
| D | Sin circuito (*status quo*) | — | Incumple D-05: con la base caída se agotan los 5 recibos y todo va a la cola de fallidos |

Fuentes oficiales (paso 2): guía del SDK de AWS para Java 2.x, ejemplos de SQS (https://docs.aws.amazon.com/sdk-for-java/latest/developer-guide/examples-sqs.html); referencia de `ReceiveMessage` (https://docs.aws.amazon.com/AWSSimpleQueueService/latest/APIReference/API_ReceiveMessage.html); documentación del circuito de Resilience4j (https://resilience4j.readme.io/docs/circuitbreaker). Versiones [NO VERIFICADO]: las fija `dev-backend` en `versions.md` contra esas fuentes.

## 3. Decisión

Opción A. El bucle recibe con `WaitTimeSeconds = 20`, `MaxNumberOfMessages = 10` y `VisibilityTimeout = 60`; por mensaje valida el esquema, entrega por el SPI en una transacción y borra en lote solo los confirmados. Un mensaje inválido se borra con motivo en registro y métrica (no se reintenta). Una excepción de dependencia cuenta para el circuito; abierto, el bucle deja de recibir y los mensajes en vuelo vuelven a la cola al vencer la visibilidad, sin gastar recibos. Criterio: coherencia literal con D-05 y explicabilidad. Cambian `backend/pom.xml`, el módulo `devices` y `versions.md`.

## 4. Consecuencias

- **Buenas.** Cada parámetro de D-05 es una propiedad de configuración con su prueba; el estado del circuito es una métrica.
- **Malas.** Bucle propio con su ciclo de vida (parada ordenada al desplegar).
- **Obligaciones.** `docs/architecture/versions.md`, página del módulo `devices` en `docs/guide/`, SPEC-006.

## 5. Mejor argumento en contra

«Spring Cloud AWS ya resuelve el sondeo y la confirmación.» Respuesta: su confirmación automática oculta el punto exacto en que se borra el mensaje, que es justo lo que INV-01 obliga a defender; el bucle propio es corto y su prueba con la base caída es la evidencia.

## 6. Condición de cambio

Reabrir si el bucle propio falla dos veces en la escalera de fallas, si la parada ordenada pierde mensajes en PV-05, o si la carga de RNF-10 (100 nodos) exige varios consumidores concurrentes. La reabre el arquitecto.

## 7. Verificación

Prueba de integración con la cola local emulada: base caída 10 min → 0 mensajes en la cola de fallidos y 0 perdidos; reentrega ×3 → 1 fila; mensaje inválido → borrado con métrica. PV-05 en la nube (LOTE-F1-11). Fila EV prevista en LOTE-F1-04.
