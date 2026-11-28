---
status: "proposed"
date: 2026-11-27
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-core
informed: tesista
---

# ADR-0021 · API pública con clave por cliente y *webhooks* firmados desde el *outbox*

Fija cómo se exponen los datos agregados a terceros y cómo se notifican eventos hacia fuera. Toca FE-87, FE-88 (FE-27 absorbida por DLT-004), RF-22, RNF-23, D-23, D-16, INV-05, INV-14, INV-15, CP-23 y CP-12. Detalle en SPEC-022. No cambia el QUÉ: no lleva delta.

## 1. Contexto

La API pública (`public-api` 1.0.0) ya existe con 7 lecturas y clave en `X-Api-Key`, pero sin ámbito por espacio ni cifras de uso, y las tablas `webhook` y `webhook_delivery` existen sin emisor. El núcleo ya publica eventos de Spring Modulith con registro de publicaciones (*outbox*) y tiene cubos de cuota en `rate_bucket`. Un tercero que recibe un *webhook* debe poder comprobar su origen, y una URL de destino mal elegida no debe convertir al núcleo en un proxy hacia la red interna (SSRF).

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A. Clave opaca por cliente con *hash* + ámbito por espacio; *webhooks* desde el *outbox* con HMAC-SHA256 y reintentos acotados | Todo en el núcleo, con las tablas existentes | Sin servicios nuevos; cuota y ámbito en la misma transacción; explicable; costo cero | El núcleo hace salidas HTTP: exige defensa SSRF propia |
| B. API Gateway con planes de uso y claves gestionadas; EventBridge API Destinations para *webhooks* | Servicios gestionados | Cuotas y reintentos resueltos por la nube | Costo variable fuera del plan gratuito; segunda frontera de autorización; ámbito por espacio no expresable en el plan de uso; contradice D-23 (todo por la CDN) |
| C. OAuth 2.0 con credenciales de cliente | Fichas de acceso de corta vida | Estándar para integraciones | Servidor de autorización adicional; desproporcionado para 7 lecturas agregadas |
| D. Sin firma: secreto en la URL del *webhook* | Simple | — | El secreto queda en registros de terceros; no protege la integridad ni la repetición |

## 3. Decisión

Se elige **A**. La clave se muestra una sola vez, se guarda como `SHA-256` con prefijo visible y se liga a una lista de espacios (`api_client_space`); la cuota por minuto se aplica con `rate_bucket` y se informa en las cabeceras `RateLimit-*`; el uso se agrega por hora. Los *webhooks* se emiten desde un oyente transaccional del *outbox*, con cuerpo CloudEvents 1.0, cabecera `Webhook-Signature: v1,<base64 HMAC-SHA256(secreto, ts + "." + cuerpo)>` con tolerancia de 300 s, 4 intentos (0, 60, 300 y 1 800 s con ± 10 %), deshabilitación tras 10 entregas muertas y reenvío manual. Defensa SSRF: solo `https` en el puerto 443, resolución previa con bloqueo de rangos privados, de enlace local y de metadatos, IP fijada en la conexión, sin redirecciones, tiempo total de 10 s y cuerpo de respuesta descartado tras 4 KB. El secreto del *webhook* se cifra con una KEK de SSM.

## 4. Consecuencias

- Positivas: costo cero; un solo punto de autorización; CP-23 y CP-12 verificables localmente.
- Negativas: el núcleo mantiene una pila de salida HTTP con su propia defensa SSRF; un pico de entregas compite con el resto del núcleo (se limita a 4 hilos).
- Neutras: la API pública sigue detrás de la CDN y sin caché en rutas autenticadas (INV-14).

## 5. Mejor argumento en contra

API Gateway resolvería cuotas, claves y estrangulamiento sin código propio y es la práctica habitual de la industria. Se descarta porque su ámbito no llega al espacio, añade costo variable (INV-15) y una segunda frontera que la monografía tendría que defender por separado.

## 6. Condición de cambio

Si los clientes externos superan 20 o la carga de entregas supera 1 000 por hora [SUPUESTO], se evalúa mover las entregas a una cola gestionada sin cambiar el formato de firma ni el contrato.

## 7. Verificación

CP-23 (cuota, 401, 403 por ámbito y cabeceras `RateLimit-*`), CP-12 (firma verificable, reintentos y reenvío), prueba de SSRF con destinos privados y redirección (SPEC-022 R12), barrido de que el secreto no aparece en registros ni respuestas.
