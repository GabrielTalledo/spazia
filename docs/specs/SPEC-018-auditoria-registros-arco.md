# SPEC-018 · Auditoría consultable, registros de la aplicación y derechos ARCO

| Campo | Valor |
|---|---|
| **Fase** | F3 |
| **Estado** | implementada (backend; la interfaz la entrega el agente de web del lote) |
| **FE** | FE-91, FE-94, FE-112 |
| **RF** | RF-26 |
| **RNF** | RNF-20 |
| **D** | D-18 |
| **INV** | INV-05 (alcance por espacio), regla de DLT-019 (auditoría solo inserción) |
| **PV/CP** | CP-27, CP-29 |
| **SD** | SD-09 (tipos PURGE y PARTITION_MAINTENANCE) |
| **Deltas activos** | DLT-019, DLT-020, DLT-025 |
| **Fuentes leídas íntegras** | 03 D-18; 03 §8 (inventario de datos personales); F3-PLAN §6 (LOTE-F3-06) |

## 1. Requisitos

- **R1.** Cuando un `admin` consulta `GET /audit-logs`, el sistema debe filtrar por actor, acción, espacio y fecha con paginación por cursor; `operator` y `user` reciben 403.
- **R2.** Cuando alguien intenta UPDATE, DELETE o TRUNCATE sobre `audit_log`, el motor debe rechazarlo (42501); la interfaz no edita auditoría.
- **R3.** Cuando la aplicación registra un mensaje desde el nivel INFO, el sistema debe escribirlo en `app_log` por lotes y sin bloquear al hilo que registra, con `correlation_id`, `msg_id`, `traceparent` y `space_id` tomados del MDC; el `correlation_id` se deriva del trace-id del `traceparent` si falta.
- **R4.** Cuando se busca por `correlation_id` (32 hex, uuid o `traceparent`) o `msg_id`, el sistema debe devolver todos los registros del recorrido nodo, cola y núcleo; el `operator` solo ve los de sus espacios asignados.
- **R5.** Cuando el planificador ejecuta PARTITION_MAINTENANCE, el sistema debe crear las particiones diarias de `app_log` y aplicar la retención de 30 días; con PURGE, debe borrar en lotes de 1000 lo vencido (ai_call 90 días, ai_conversation al vencer, sesiones vencidas, reservas de más de 12 meses según 03 §8).
- **R6.** Cuando una persona pide exportar sus datos, el sistema debe entregar un archivo JSON con lo guardado de ella; al borrar su cuenta, debe eliminar sus filas personales, anonimizar la cuenta y verificar en la misma transacción que no queden residuales (si queda alguno, revierte).
- **R7 (FE-94).** Rectificación: `PATCH /me` corrige `display_name` (1 a 80 caracteres) y audita `identity.profile.rectified` sin guardar valores; consentimiento y preferencias ya los cubren `/me/notification-consents` y `/me/preferences`. Retención: `GET /privacy/retention` (solo lectura) lista plazo y mecanismo por tipo de dato; cada PURGE audita `operations.retention.purged` con lo borrado por tabla.

**Criterios de aceptación.**
- **R2.** Dado un registro de auditoría, cuando se ejecuta UPDATE o DELETE con la identidad de la aplicación, entonces falla y la fila no cambia.
- **R4.** Dado el mismo `traceparent` en dos espacios, cuando el operador de uno busca por `correlation_id`, entonces ve una fila; el admin ve las dos; pedir `space_id` ajeno devuelve 403.
- **R5.** Dadas 2 500 filas vencidas y 3 vigentes, cuando corre PURGE, entonces quedan 3.
- **R6.** Dado un usuario con datos en todas las tablas del inventario, cuando borra su cuenta, entonces `verify` devuelve vacío y el correo queda anonimizado.

**Fuera de alcance.** La interfaz de estas rutas; el envío de `space_id` por el consumidor de ingesta (ver Seguridad).

## 2. Diseño

- **Contratos.** `GET /audit-logs` y `GET /app-logs` ya existían; `GET /me/data-export` suma el parámetro `download=true` (descarga) y `DataExport.url` pasa a `uri-reference` (aditivo, OpenAPI 1.6.x).
- **Módulos.** `shared.logging` (appender y escritor; `TraceIds` público), `audit` (consultas), `operations` (manejadores del planificador), `identity.internal.privacy` (exportar y borrar). `audit` suma `shared :: web` y `shared :: logging`.
- **Datos y migraciones.** `V202611271410`: `maintain_log_partitions()` (SECURITY DEFINER, solo ejecutable por la aplicación).
- **Eventos.** Ninguno nuevo.
- **Seguridad por rol y espacio.** El alcance del operador sale de `space_assignment` en cada petición. Los registros sin `space_id` solo los ve `admin`.
- **Resiliencia.** Cola acotada de 10 000; si está llena se descarta y se cuenta; si la base falla, el lote va a la salida estándar (D-18).

## 3. Pruebas

`AuditAndAppLogApiTest` (R1 a R4), `RetentionAndPartitionsTest` (R5) y `PrivacyArcoTest` (R6, CP-29) y `PrivacyRectifyAndRetentionTest` (R7). CP-27 en la nube queda [NO VERIFICADO] hasta el arnés del lote 08.
