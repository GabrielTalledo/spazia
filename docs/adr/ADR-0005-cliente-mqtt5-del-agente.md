---
status: "accepted"
date: 2026-11-25
decision-makers: arquitecto del proyecto; acepta el orquestador antes de LOTE-F1-07
consulted: responsable del borde
informed: responsables del núcleo y de calidad
---

# ADR-0005 · Cliente MQTT 5 del agente `spazia_node`

Registra la biblioteca con que el agente se conecta a AWS IoT Core por MQTT 5 con TLS mutuo y usa *Shadow* y *Jobs*. Toca D-06, D-05, D-07, INV-01, INV-08, RNF-07, RNF-12 y RNF-15; implementa SPEC-006 R29 a R32. No cambia el QUÉ: no requiere delta.

## 1. Contexto

- D-06 (paso 1 del método) fija un agente asyncio con el SDK oficial de dispositivos, MQTT 5, *Shadow* y *Jobs*; SPEC-005 ya nombra `awsiotsdk`.
- D-05 fija `keep-alive` 60 s, sesión persistente de 1 h, QoS 1, reconexión de 1 a 120 s con *jitter* y ≤ 10 mensajes en vuelo.
- `edge/pyproject.toml` no declara aún dependencias de ejecución.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | SDK de dispositivos de AWS IoT para Python v2 (`awsiotsdk`), cliente MQTT 5 | Oficial; MQTT 5, *Shadow* y *Jobs* en una pieza; reconexión con *jitter* configurable | Extensión nativa (CRT) que pesa en memoria; API con *futures* que hay que adaptar a asyncio |
| B | `paho-mqtt` 2.x con MQTT 5 y *Shadow*/*Jobs* escritos a mano | Puro Python, liviano | Reimplementa tópicos reservados de *Shadow* y *Jobs*; se aparta de D-06 |
| C | `aiomqtt` sobre `paho-mqtt` | Nativo asyncio | Igual que B, más una capa |
| D | No decidir | — | LOTE-F1-07 no puede empezar |

Fuentes oficiales (paso 2): repositorio y guía MQTT 5 del SDK (https://github.com/aws/aws-iot-device-sdk-python-v2 y su `documents/MQTT5_Userguide.md`); guía de AWS IoT Core sobre MQTT 5 (https://docs.aws.amazon.com/iot/latest/developerguide/mqtt.html). Versión [NO VERIFICADO]: la fija `dev-edge` con *hash* en `requirements*.txt` y `versions.md`.

## 3. Decisión

Opción A, envuelta en un adaptador propio (`spazia_node.transport`) que traduce los *futures* a asyncio y es la única pieza que importa el SDK; el resto del agente y el emulador hablan con el adaptador, y las pruebas usan un doble del adaptador. Criterio: coherencia con D-06 y menos código propio en la parte de seguridad. Cambian `edge/pyproject.toml`, `edge/requirements*.txt` y `versions.md`.

## 4. Consecuencias

- **Buenas.** TLS mutuo, *Shadow* y *Jobs* oficiales; la cola local (INV-01) queda separada del transporte.
- **Malas.** La extensión nativa puede acercar el agente al tope de RNF-15 (150 MB) y N instancias del emulador comparten un proceso [SUPUESTO: un cliente por nodo emulado].
- **Obligaciones.** Medir RSS del agente en LOTE-F1-07; página del borde en `docs/guide/`.

## 5. Mejor argumento en contra

«`paho-mqtt` es más liviano y más conocido.» Respuesta: obliga a escribir a mano los tópicos de *Shadow* y *Jobs* y la reconexión, justo donde un error rompe INV-08 o RNF-12; el adaptador permite cambiar si la medición lo exige (sección 6).

## 6. Condición de cambio

Reabrir si el agente con el SDK supera 150 MB de RSS o 10 % de CPU media (RNF-15, MEDIDO en LOTE-F1-07 o PV-09), o si el emulador no sostiene 100 nodos en una instancia por el costo del cliente. La reabre el responsable del borde con el arquitecto.

## 7. Verificación

Pruebas del agente con el doble del adaptador (reconexión, QoS 1, en vuelo ≤ 10); prueba en la nube con un *thing* real (LOTE-F1-08); medición de RSS y CPU con fila EV en LOTE-F1-07.
