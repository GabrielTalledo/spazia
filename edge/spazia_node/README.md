# Paquete `spazia_node`

Agente del nodo. Lee los sensores a través de controladores, valida y publica las lecturas por MQTT, aplica
la configuración y las órdenes recibidas y conserva en una cola local lo que no pudo enviar para reenviarlo al
recuperar la conexión.

Convenciones: Python 3, `snake_case`, formato con Ruff, comentarios en español.

**Estado.** Agente con MQTT 5, cola local, *Shadow* `config`, órdenes, HAL de cinco interfaces, latido y servicio systemd (LOTE-F1-07); emulador por línea de comandos. Aprovisionamiento por nodo y flotas web, después.
