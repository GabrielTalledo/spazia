# Módulo `devices`

**Estado.** Ingesta implementada (LOTE-F1-04, SPEC-006 R11 a R18 y R45 a R47): consumidor de la cola, validación, enrutamiento por tipo, presencia, eventos y cuarentena por tasa. Órdenes, *Shadow*, configuración y el adaptador real de AWS IoT llegan en LOTE-F1-06.

## 1. Responsabilidad
Nodos, configuración, órdenes, eventos, vistas de la cámara, modelos y despliegues; concentra las tres vías hacia el nodo y la cuarentena de un nodo desbocado. Fuente: 06 §3, D-05, D-07, D-27. Qué no hace: no guarda lecturas ni conteos (los entrega a `telemetry` y `occupancy` por el puerto `NodeMessageHandler`), no lee tablas de otro módulo ni usa clases de `internal` ajenas.

## 2. API
Paquete raíz `pe.edu.pucp.tesis.spazia.devices`:
- `NodeMessageHandler` (puerto que implementan otros módulos, uno por `kind`), `NodeMessage` (mensaje ya validado, con el espacio resuelto en el servidor desde `node_assignment`, INV-06; incluye `live(ts)` de R15 y `tsSkewed(ts)` de X-01), `HandlerResult`, `RejectReason` (lista cerrada de R47) y `RejectedMessageException`.
- `ModelCatalog`: `nombre@versión` → `model_version_id`.
- `DeviceGateway`: puerto para desactivar el certificado de un nodo; hoy lo cumple `InMemoryDeviceGateway` (LOTE-F1-06 trae el adaptador de AWS).
- Evento `NodeQuarantined(nodeId, state, at)`.

Dependencias permitidas: `shared`, `space`, `audit` (CP-03).

## 3. Flujo de un mensaje
`SqsNodeMessageSource` (ADR-0004: espera de 20 s, lotes de 10, visibilidad de 60 s, circuito de Resilience4j) → `IngestPipeline`:
1. Lee el JSON, quita los campos que agrega la regla y valida contra `contracts/schemas` (`schema_invalid`).
2. `RateGuard` cuenta el mensaje con el reloj de `received_at` en su propia transacción (la presencia no cuenta).
3. En una transacción: resuelve nodo y espacio (`unknown_node`, `unassigned_node`) y llama al manejador del `kind`.
4. Borra el mensaje de la cola solo tras confirmar (INV-01). Un rechazo se borra con su motivo; un error inesperado se reintenta hasta 5 recibos y pasa a la cola de fallidos (runbook `docs/runbooks/ingest-dlq-redrive.md`).

## 4. Cuarentena por tasa (INV-15, R46, decisión 12)
- Cuenta por segundo de `received_at` en `rate_bucket(node_msg, <node_id>/<epoch>)` (una fila por segundo; se borran las de más de 10 min): el orden de entrega de SQS estándar no la altera ni regala fichas. Del 6.º mensaje de un mismo segundo en adelante (más de 5 msg/s), el mensaje se descarta con `rate_limited`, el nodo pasa a `quarantined` y se publica `NodeQuarantined`. Sale solo tras 60 s sin exceso [SUPUESTO].
- Cubo `rate_bucket(node_burst, <node_id>)` de 500 fichas que se rellena a 50/s: se vacía con 100 msg/s durante 10 s. Entonces, si queda cupo en `rate_bucket(node_burst, fleet)` (1 corte por hora en la flota), el nodo pasa a `cut`, se llama a `DeviceGateway.deactivateCertificate` y se escribe 1 fila `node.cut` en `audit_log`; si no, solo queda en cuarentena. De `cut` se sale a mano (LOTE-F1-06).
- Una cola atrasada tras un corte llega con `received_at` del momento real de entrega, así que 600 mensajes a 4 msg/s no disparan nada.
- Parámetros `spazia.ingest.rate.*` (tasa por nodo, tasa y segundos de ráfaga, calma para salir).

## 5. Tablas
`node` (`presence_event`, `presence_at`, `quarantine_state`, `quarantined_at`), `node_event`, `node_assignment` (lectura), `model_version` (lectura), `rate_bucket` (alcances `node_msg`, `node_burst`). Detalle en `docs/architecture/data-model.md` §3.2 y §3.14.

## 6. Métricas
`ingest_messages_total{outcome}`, `ingest_duplicates_total`, `ingest_rejected_total{reason}`, `ingest_quarantined_nodes` y el estado del circuito. El registro lleva `msg_id` y `traceparent` en el MDC, sin datos personales.

## 7. Pruebas
`IngestPipelineTest` (INV-02, R18, R45, R47), `SqsIngestTest` (INV-01, R11, R14) y `RateQuarantineTest` (INV-15, CP-39, R46: 6 msg/s, 120 msg/s × 10 s con segundo nodo, cola atrasada a 4 msg/s), además de `ModuleBoundariesTest` (CP-03).

## 8. Decisiones
D-02, RNF-22; D-05, D-07, D-27; ADR-0004; DLT-020, DLT-028. Dibujo de las dependencias: `docs/architecture/c4-components.md`.
