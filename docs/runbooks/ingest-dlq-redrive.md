# Ingesta: reingreso desde la cola de fallidos

Procedimiento de 03 D-05 (cola de fallidos y circuito), ADR-0004 y SPEC-006 §2. Se aplica cuando suena la alarma de la cola de fallidos. Se prueba en PV-05 (base caída 30 min: 0 mensajes perdidos y 0 en fallidos al final).

## Contexto
- Cola principal `tesis-spazia-<entorno>-ingest` (estándar): espera larga de 20 s, lotes de 10, visibilidad de 60 s, `maxReceiveCount = 5`.
- Cola de fallidos `tesis-spazia-<entorno>-ingest-dlq`: retiene 14 días y **su alarma se dispara con 1 mensaje** (la IaC de LOTE-F1-03 la define). Con 14 días de retención hay margen, pero un mensaje en fallidos es una lectura que todavía no está en la base.
- A fallidos solo llegan dos cosas: mensajes que la regla de IoT no pudo entregar (acción de error) y mensajes cuyo procesamiento falló 5 veces por un error inesperado. La base caída **no** los manda ahí: el circuito se abre y el consumidor deja de recibir (R14). Un mensaje inválido tampoco: se borra con su motivo (`ingest_rejected_total{reason}`).

## Diagnóstico (antes de reingresar)
1. Métricas del núcleo (Actuator/Prometheus):
   - `ingest_messages_total{outcome}`: aceptados y rechazados.
   - `ingest_rejected_total{reason}`: motivos `schema_invalid`, `unknown_node`, `unassigned_node`, `partition_out_of_range`, `variable_not_enabled`, `value_out_of_range`, `rate_limited` (R47).
   - `ingest_duplicates_total`: reenvíos descartados (normal tras un corte).
   - `ingest_quarantined_nodes`: nodos en cuarentena o cortados (INV-15).
2. Registro estructurado del núcleo: buscar por `msg_id` y `traceparent` de un mensaje de la cola de fallidos (están en el cuerpo).
3. Leer 1 a 3 mensajes de fallidos **sin borrarlos** (consola de SQS, «Ver mensajes») y anotar `kind`, `node_id` y el atributo de error de la regla, si existe.
4. Corregir la causa antes de seguir: un error del núcleo se arregla y se despliega; un nodo sin asignación se asigna. Reingresar sin corregir solo devuelve los mensajes a fallidos 5 recibos después.

## Reingreso
1. Confirmar que el circuito está cerrado y que el núcleo consume (crece `ingest_messages_total`).
2. Consola de SQS → cola `-ingest-dlq` → «Iniciar reingreso a la fuente» (*redrive* a la cola de origen), velocidad por defecto. Con la CLI, `aws sqs start-message-move-task --source-arn <arn de la dlq>` (perfil de despliegue, registrado en la bitácora).
3. Esperar a que la tarea de movimiento termine (`list-message-move-tasks`).

## Comprobación final
- La cola de fallidos queda en 0 mensajes y la alarma vuelve a OK.
- `ingest_messages_total{outcome="accepted"}` creció en el número de mensajes reingresados, menos los duplicados (`ingest_duplicates_total`), que son esperables: la inserción es idempotente (INV-02).
- Ningún mensaje volvió a fallidos en los 5 minutos siguientes (5 recibos × 60 s).

## Cómo deshacer
El reingreso no se deshace ni hace falta: la ingesta es idempotente y un mensaje repetido no crea filas. Si los mensajes vuelven a fallidos, detener la tarea de movimiento (`cancel-message-move-task`), dejar los mensajes en fallidos (14 días) y volver al diagnóstico.
