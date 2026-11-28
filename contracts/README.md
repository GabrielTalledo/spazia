# Contratos

Los contratos se definen y versionan antes que las implementaciones que los usan. Cada cambio de un contrato
actualiza sus ejemplos y las pruebas que los validan.

| Carpeta | Contenido |
|---|---|
| `openapi/` | OpenAPI 3.1 de la API del núcleo y del chat del asistente |
| `asyncapi/` | AsyncAPI de los tópicos MQTT y de los mensajes entre el nodo y la nube |
| `schemas/` | JSON Schema de mensajes, configuración y órdenes |
| `examples/` | Ejemplos de cada mensaje y respuesta, validados contra sus esquemas |
| `harness/` | Arnés CP-01 y de compatibilidad: `python -X utf8 contracts/harness/run.py` (código ≠ 0 ante cualquier hallazgo). `harness/fixtures/agent-params-schema/` fija el SHA-256 canónico del esquema de parámetros del agente que comparten núcleo y nodo (ADR-0024 P2) |
