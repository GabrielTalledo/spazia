---
status: "proposed"
date: 2026-11-27
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-core, dev-edge, dev-front
informed: tesista
---

# ADR-0023 · Vista instantánea por cliente MQTT efímero y respuesta HTTP sin persistencia

Fija cómo una imagen censurada viaja del nodo al navegador sin persistir en ningún punto. Toca FE-103, FE-66, RF-28, RNF-14, D-27, D-07, DLT-016, DLT-017, INV-05, INV-06, INV-07, INV-14, INV-15, CP-22 y PV-07 (g). Detalle en SPEC-024. No cambia el QUÉ: no lleva delta.

## 1. Contexto

D-27 permite una vista instantánea censurada, de 60 s en pantalla, sin descarga y con motivo. El núcleo ya publica órdenes por `DeviceGateway`, pero no recibe mensajes de IoT Core: la ingesta llega por reglas a la cola. Una imagen que pasara por la regla, la cola o el depósito quedaría persistida al menos unos segundos, lo que viola INV-07.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A. Cliente MQTT efímero por consulta (WebSocket SigV4, rol de la instancia, ≤ 30 s) suscrito solo al tópico de la solicitud; imagen en la respuesta HTTP | Camino directo nodo → *broker* → núcleo → navegador | Nada se escribe; tópico único por solicitud; política IoT estrecha (INV-06) | Latencia de conexión por consulta; el núcleo mantiene una sesión MQTT breve |
| B. Nodo sube a S3 con URL prefirmada y el navegador la lee | Patrón común | Simple en el nodo | El objeto existe en el depósito (aunque sea minutos): viola INV-07 |
| C. Regla de IoT → Lambda → WebSocket al navegador | Sin cliente en el núcleo | Escala sola | La regla y los registros de Lambda pueden retener la carga; servicio y costo adicionales; autorización duplicada |
| D. Suscripción permanente del núcleo a `snapshots/#` | Sin latencia de conexión | Rápida | Amplía el permiso de recepción a todos los nodos de forma permanente; contraria a INV-06 |

## 3. Decisión

Se elige **A**. Por cada solicitud el núcleo comprueba alcance, cuota (6 por hora y 20 por día por usuario y espacio) y que el conteo esté operativo; abre un cliente con identificador `tesis-spazia-<env>-snap-<uuid>`, se suscribe al tópico exacto `…/snapshots/{command_id}` (QoS 0, sin retención), publica la orden y espera hasta 30 s. La imagen (≤ 320 px, desenfoque global y bloques opacos, JPEG ≤ 100 KB) se escribe en la respuesta con `Cache-Control: no-store` y se descarta; si no llega, 504 y orden `expired`. El navegador la muestra desde memoria 60 s y revoca el `blob:`; `purpose = config` es solo de `admin` y vive mientras se edita el polígono. Solo se audita la metainformación.

## 4. Consecuencias

- Positivas: INV-07 se demuestra con un barrido simple (depósitos, base, registros, navegador); la política del cliente efímero no puede recibir telemetría ni otras imágenes.
- Negativas: cada vista paga el costo de conexión TLS + SigV4 (medido en LOTE-F4-07); el núcleo mantiene una dependencia del SDK de IoT.
- Neutras: la orden sigue el ciclo de D-07 y su TTL interactivo de 60 s (DLT-016).

## 5. Mejor argumento en contra

La opción D sería más rápida y sencilla de operar. Se descarta porque un permiso de recepción permanente sobre todas las imágenes amplía el radio de un compromiso del núcleo, y la cuota de 20 vistas por día hace irrelevante la latencia de conexión.

## 6. Condición de cambio

Si el p95 de la vista supera 5 s por la conexión, se evalúa un grupo de clientes de vida ≤ 30 s con el mismo prefijo y política, sin cambiar el tópico por solicitud.

## 7. Verificación

CP-22 ampliado (0 objetos, 0 filas, 0 registros y 0 entradas del navegador con imagen), PV-07 (g) con la política real, 504 en ≤ 31 s con el nodo silencioso, 409 con el conteo apagado y 429 al superar la cuota.
