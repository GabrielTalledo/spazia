# Cliente de ejemplo de la API pública

Ejemplo mínimo en Python 3.11+ sin dependencias externas: consulta las condiciones actuales de un espacio y verifica la firma de un webhook recibido.

## Consulta
```sh
export SPAZIA_URL=https://<dominio>
export SPAZIA_API_KEY=...   # la clave se ve una sola vez al crear el cliente; guárdala en un gestor de secretos
python client.py current <space_id>
```
La clave va siempre en la cabecera `X-Api-Key`; en la dirección se rechaza con 400. Respeta `RateLimit-Remaining` y, ante 429, espera los segundos de `Retry-After`.

## Verificación de un webhook
`verify_webhook(secret, headers, body)` recalcula `v1,` + base64(HMAC-SHA256(secreto, `Webhook-Timestamp` + "." + cuerpo)) sobre el cuerpo exacto recibido, compara en tiempo constante y rechaza marcas con más de 300 s de desfase. Usa `Webhook-Id` o el `id` del CloudEvent para descartar duplicados: un reenvío conserva el mismo `id`.

## Prueba
Comprueba el verificador con un vector fijo, un cuerpo alterado y una marca vencida:
```sh
python -m unittest -v test_client
```
