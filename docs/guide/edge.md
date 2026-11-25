# Nodo y emulador (esqueleto)

**Estado.** Esqueleto de SPEC-005 §2.4 (LOTE-F0-06). El enlace MQTT real, el aprovisionamiento y las flotas desde la web llegan en F1. Código: `edge/spazia_node/`.

## 1. Qué hace
El agente `spazia_node` es Python `asyncio`. Cada minuto lee los sensores por una capa de abstracción (`hal/`: sensor ambiental, pantalla, zumbador, fuente de conteo y reloj; controlador real y simulado elegido por un archivo local), agrega con `MinuteAggregator`, arma el sobre v1 y guarda el mensaje en la cola local antes de publicar. El emulador ejecuta ese mismo agente con controladores simulados para N nodos.

## 2. Cómo fluye
```mermaid
flowchart LR
  HAL["hal: sensores"] --> AG[aggregator por minuto]
  AG --> EV["envelope: sobre v1"]
  EV --> Q[("queue.py<br/>SQLite WAL")]
  Q -->|pending| PUB["Publisher<br/>(FilePublisher en F0)"]
  PUB -->|acuse| Q
```
- El mensaje se guarda primero; solo se borra tras el acuse del publicador. Con el publicador caído los mensajes quedan en la cola y salen en orden al volver.
- `queue.py`: tabla `outbox(id, topic, payload, created_at, acked)`, WAL, un único escritor; purga lo confirmado y lo de más de 7 días; `queue_high` se emite al superar el umbral.
- El sobre lleva `v`, `msg_id` (UUIDv7 propio, RFC 9562), `sent_at`, `config_version`, `reason` y `traceparent` opcional; `node_id` y `kind` van solo en el tópico (INV-06).
- Minutos sin muestras: valores nulos y `n=0`, nunca ceros inventados (INV-03).
- Emulador: `python -m spazia_node.emulator --nodes N --minutes M --seed S --out DIR` con reloj acelerado; escribe `DIR/<node_id>.jsonl` con `{"topic", "payload"}` por mensaje. Tipos: `readings`, `occupancy`, `heartbeat`, `event`.

## 3. Pruebas
`python -m ruff check . && python -m ruff format --check . && python -m pytest -q` en `edge/`. `test_queue_and_envelope.py` cubre la cola y el sobre; `test_emulator_contracts.py` valida los mensajes contra `contracts/schemas`. Escenario protegido CP-01 del emulador 6/6 (MEDIDO). Donde se muestre al administrador, el emulador se rotula «Nodo emulado».

## 4. Decisiones
D-06 (agente con cola local), CP-01, SPEC-005 R15 a R18. La cola usa SQLite porque un único escritor y WAL bastan para un nodo.

## Preguntas de defensa
1. **¿Qué pasa si se corta la red?** Los mensajes ya están en la cola SQLite; se reenvían en orden al volver el publicador y solo entonces se borran (prueba C10).
2. **¿Por qué `node_id` y `kind` no van en el cuerpo?** Se derivan del tópico; así el cuerpo no puede contradecir a quien lo publica (INV-06).
3. **¿Cómo se distingue «sin muestras» de «cero personas»?** Con nulos y `n=0`; el cero solo existe si hubo conteo (INV-03).
4. **¿Cómo se sabe que el emulador no inventa un formato?** Sus mensajes se validan contra `contracts/schemas` con `jsonschema` (CP-01).
5. **¿Por qué se implementa el UUIDv7 a mano?** Python 3.12 no trae `uuid7`; se sigue RFC 9562 para tener identificadores únicos y ordenables por tiempo.
