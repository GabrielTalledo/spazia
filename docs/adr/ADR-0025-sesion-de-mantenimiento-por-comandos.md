---
status: "proposed"
date: 2026-11-29
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-core, dev-edge, dev-infra, qa
informed: tesista
---

# ADR-0025 · Sesión de mantenimiento acotada por comandos cerrados, sin túnel ni SSH

## 1. Contexto

FE-62 se llamó en el inventario original «Túnel de mantenimiento remoto». El Anexo A.6.3 de 02 la retiró con el motivo «se usa reinicio de servicio, registros y telemetría», y SD-14 mantuvo el retiro. DLT-004 la repuso en N4 para F5 por pedido del tesista, y la decisión DPR-064 pidió cumplirla sin abrir acceso interactivo al nodo. Las restricciones vigentes:

- INV-06: un nodo solo actúa en su propio ámbito y solo ejecuta órdenes dirigidas a él.
- INV-08: cada orden se ejecuta a lo sumo una vez y vence (`expires_at`).
- INV-07: no se guardan ni transmiten imágenes.
- El nodo no expone puertos de entrada: todo llega por MQTT saliente con certificado X.509 (contrato de comandos `command.v1`, catálogo `command-catalog.v1.json` con clases `interactive` y `maintenance`).
- RNF-11 (100 USD/mes) y la operación sin personal de guardia: un servicio de acceso remoto adicional cuesta y amplía la superficie.

La pregunta es cómo dar al administrador diagnóstico remoto suficiente para resolver fallas sin crear un canal de consola.

## 2. Opciones consideradas

| Opción | Descripción | A favor | En contra |
|---|---|---|---|
| A · Sin cambio | Solo los comandos de mantenimiento vigentes (`restart_service`, `sync_time`, `flush_queue`, `update_config`) y la telemetría | Ninguna superficie nueva | FE-62 queda sin cumplir; sin registros ni estado de servicios, cada falla exige visita |
| B · Túnel seguro (AWS IoT Secure Tunneling o SSH inverso) | Sesión interactiva con consola del nodo, abierta por el administrador | Diagnóstico ilimitado; práctica habitual en flotas | Contradice el motivo de A.6.3 y DPR-064; consola arbitraria, difícil de auditar línea por línea; costo por túnel; un secreto expuesto da control total del nodo |
| C · Sesión acotada por comandos cerrados | Ventana de 30 min abierta por `admin` con motivo, en la que solo se admiten siete diagnósticos tipados más los comandos de mantenimiento vigentes, por la cola MQTT existente | Cumple FE-62 sin consola; cada acción tiene esquema, resultado tipado y auditoría; reutiliza la cola, la validez y la idempotencia de comandos; costo nulo adicional | Diagnóstico limitado a lo previsto; un caso no cubierto exige un tipo nuevo (cambio de contrato) |

## 3. Decisión

Se elige **C**. La sesión (`maintenance_session` en `operations`) la abre solo `admin`, con motivo de 10 a 200 caracteres, vence a los 30 min [SUPUESTO] desde la apertura sin prórroga, admite una abierta por nodo y hasta 30 comandos. La lista cerrada es la de SPEC-030 §2.3: `diag_system_status`, `diag_service_status`, `diag_network`, `diag_queue_status`, `diag_tail_logs`, `diag_sensor_read` (sin cámara) y `diag_clock`, más `restart_service`, `sync_time` y `flush_queue`. Los diagnósticos forman la clase nueva `diagnostic` del catálogo (validez 60 s, solo `admin`); cada comando lleva `session_id` y `session_expires_at`, y el nodo lo rechaza (`session_invalid`) si faltan o vencieron según su reloj con tolerancia de 60 s, o (`wrong_target`) si no es el destino. El resultado vuelve en el campo opcional `result` del *ack* (`diagnostic-result.v1`, ≤ 8 KiB, secretos y direcciones internas enmascarados). La funcionalidad se rotula «Sesión de mantenimiento» en la interfaz; el término «túnel» no se usa.

## 4. Consecuencias

**Buenas.**
- FE-62 se cumple con la razón del retiro intacta: no hay consola, túnel, SSH ni puerto de entrada.
- Cada acción remota queda en `audit_log` con actor, motivo, tipo y resultado, explicable en la defensa.
- Reutiliza INV-08 (validez y a lo sumo una ejecución) y la ruta MQTT existente; costo adicional nulo (CALCULADO: sin servicio nuevo).

**Malas.**
- Fallas fuera de lo previsto (por ejemplo, un archivo de configuración corrupto) siguen exigiendo visita o `update_config`.
- El nodo depende de su reloj para validar la sesión; con el reloj muy desviado rechaza comandos (se mitiga con `sync_time`, que no exige sesión).

**Obligaciones.**
- Cambios aditivos en `command-catalog.v1.json`, `command.v1`, `ack.v1` y el esquema nuevo `diagnostic-result.v1` (LOTE-F5-01).
- El nodo implementa los ejecutores en `spazia_node/maintenance.py` sin `subprocess` con entrada de la nube: los parámetros solo eligen entre valores enumerados.
- Añadir un tipo de diagnóstico exige cambio de contrato y actualizar esta ADR.

## 5. Mejor argumento en contra

Un túnel administrado (opción B) es la práctica de la industria y resolvería cualquier falla en una sola sesión; limitar el diagnóstico a siete comandos puede obligar a viajes al campo que un túnel habría evitado. Se responde que el piloto tiene pocos nodos a una distancia corta, que la telemetría y los registros recientes cubren las fallas vistas en el MVP y en F2 a F4, y que el riesgo de una consola remota sobre un nodo instalado en un espacio público pesa más que el costo de un viaje ocasional.

## 6. Condición de cambio

Se reabre si, durante el piloto, dos o más fallas en un mes exigen visita y habrían sido resueltas con acceso interactivo, o si la flota supera 20 nodos; la alternativa sería B con aprobación por dos personas y grabación de la sesión, por `procesos/cambio.md`.

## 7. Verificación

- Prueba de integración con reloj fijo: apertura, comando aceptado, 409 a los 30 min 1 s, estado `expired` y tres filas de auditoría (SPEC-030 R8, R9, R12).
- Prueba del nodo y del emulador: `session_invalid`, `wrong_target`, resultado ≤ 8 KiB con secreto de prueba enmascarado (R10, R11).
- `rg` en `edge/spazia_node/` sin `shell=True` ni lectura de órdenes libres desde la carga del comando (revisión de `seguridad`).
- Evidencia EV de FE-62 en LOTE-F5-08.
