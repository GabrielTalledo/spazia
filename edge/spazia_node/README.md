# Paquete `spazia_node`

Agente del nodo. Lee los sensores a través de controladores, valida y publica las lecturas por MQTT, aplica
la configuración y las órdenes recibidas y conserva en una cola local lo que no pudo enviar para reenviarlo al
recuperar la conexión.

Convenciones: Python 3, `snake_case`, formato con Ruff, comentarios en español.

**Estado.** Agente con cola local, controladores simulados y emulador por línea de comandos (F0); MQTT y flotas web llegan en F1.
