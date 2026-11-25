# Borde (`edge/`)

Agente que corre en el nodo de campo y su emulador.

- `spazia_node/`: agente del nodo (Python, `asyncio`, cola local con SQLite en modo WAL, MQTT 5 con TLS mutuo).
- Controladores reales para el nodo físico y controladores simulados para el emulador, con la misma lógica de agente.
- Emulador con interfaz web: flotas de 1 a 50 nodos, escenarios, fallas, reloj acelerado y reenvío de histórico.

**Estado.** Agente con MQTT 5, cola local, *Shadow* `config`, órdenes, HAL de cinco interfaces, latido y servicio systemd (LOTE-F1-07); emulador por línea de comandos. Aprovisionamiento por nodo y flotas web, después.
