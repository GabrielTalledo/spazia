# Borde (`edge/`)

Agente que corre en el nodo de campo y su emulador.

- `spazia_node/`: agente del nodo (Python, `asyncio`, cola local con SQLite en modo WAL, MQTT 5 con TLS mutuo).
- Controladores reales para el nodo físico y controladores simulados para el emulador, con la misma lógica de agente.
- Emulador con interfaz web: flotas de 1 a 50 nodos, escenarios, fallas, reloj acelerado y reenvío de histórico.

**Estado.** Sin código todavía.
