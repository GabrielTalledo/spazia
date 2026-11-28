---
status: "proposed"
date: 2026-11-27
decision-makers: arquitecto de Spazia
consulted: implementador de notification, seguridad
informed: tesista
---

# ADR-0020 · Baja de correos en un clic con token HMAC firmado y esquema de seguridad propio

Fija cómo una persona deja de recibir un tipo de correo con un clic, desde su cliente de correo o desde el pie, sin sesión. Toca FE-202 (CAMBIO-007), DLT-045, DLT-015 (correo solo con consentimiento), D-17, RFC 8058 y las reglas de `docs/research/F4-correos.md` (POST sin *cookies*, efecto inmediato, ≤ 2 días). Especificación: SPEC-021 R13, R14 y §2.1. No cambia el QUÉ más allá de DLT-045.

## 1. Contexto

Los proveedores de correo masivo exigen `List-Unsubscribe` con `List-Unsubscribe-Post: List-Unsubscribe=One-Click` en los correos opcionales y aplican la baja con un POST sin *cookies* ni sesión. El contrato de Spazia solo admite como anónimas `/auth/login`, `/auth/callback` y `/api/v1/health` (CP-01), así que una ruta abierta rompería esa regla. La URL viaja en correos que se reenvían y quedan en buzones: debe servir solo para su propósito, no debe revelar el correo ni el identificador y debe tolerar repeticiones (los clientes reintentan). Decisión del orquestador: las cabeceras van solo en los correos opcionales; los transaccionales llevan solo el enlace a preferencias.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Ruta pública sin autenticación con el identificador del usuario | Simple | Cualquiera da de baja a otro; rompe CP-01 |
| B | Enlace a la página de preferencias con inicio de sesión | Sin superficie nueva | No cumple el POST en un clic sin sesión; los proveedores lo rechazan |
| C | Token opaco aleatorio guardado en la base por correo enviado | Revocable uno a uno | Una fila por correo (presupuesto de 80/día, pero crece); búsqueda en cada clic |
| D | Token autocontenido `v1.<kid>.<payload>.<firma>` con HMAC-SHA256 sobre usuario, tipo, emisión, vencimiento y *nonce*; clave en SSM con rotación por `kid`; esquema de seguridad `unsubscribe_token` (apiKey en la consulta) | Sin estado al emitir; efecto acotado a un tipo de una persona; rotación sin invalidar de golpe; el arnés lo ve como ruta autenticada | Revocar un token individual no es posible antes de su vencimiento (su único efecto es dar de baja, así que el abuso es inocuo) |

## 3. Decisión

Opción D. Formato `v1.<kid>.<payload_b64url>.<firma_b64url>`, con `payload` JSON canónico `{"u": usuario, "k": tipo, "iat": emisión, "exp": vencimiento, "n": nonce de 96 bits}`, vencimiento de 60 días [SUPUESTO] y firma HMAC-SHA256 (comparación en tiempo constante). Claves en SSM SecureString bajo `/tesis-spazia/<entorno>/email/unsubscribe-hmac/<kid>` [SUPUESTO de ruta], una activa para firmar y la anterior aceptada para verificar hasta retirarla. Respuestas de `POST /api/v1/email-unsubscribe`: 204 ante todo token válido (aplicado ahora, ya aplicado o cuenta inexistente: efecto único); 400 token o cuerpo mal formado; 401 firma inválida o vencido; 403 tipo no apto para baja (`alert_critical`, `reservation`); 404 `kid` desconocido o retirado; 429 por tasa. La baja se aplica en la misma petición (`email_kind_preference.enabled = false`, `source = one_click`) y se registra el *hash* del token en `email_unsubscribe_token_use`. `GET /api/v1/email-unsubscribe` solo describe el tipo para la página de confirmación `/email/unsubscribe`, que exige pulsar un botón: un `GET` nunca da de baja (los antivirus de correo abren enlaces). El parámetro `token` se redacta de registros y trazas, y la ruta queda fuera de CSRF de sesión (no hay sesión).

## 4. Consecuencias

- **Buenas.** Cumple RFC 8058 y las reglas de los proveedores; CP-01 no cambia; sin estado por correo enviado; el token no expone el correo.
- **Malas.** Una clave filtrada permite dar de baja a cualquiera hasta rotarla (impacto acotado: solo desactiva correos opcionales); la redacción de la consulta debe cubrir el *proxy*, la CDN y la aplicación.
- **Obligaciones.** Esquema `unsubscribe_token` en el OpenAPI; parámetro SSM y permiso de lectura en la IaC (LOTE-F4-04); `docs/guide/` de `notification`; texto de DLT-045 precisado (204 ante todo token válido); registro de la decisión de cabeceras en DPR.

## 5. Mejor argumento en contra

«Un token sin estado no se puede revocar; un token por correo en la base es más seguro.» Respuesta: el único efecto del token es desactivar un tipo de correo opcional de su dueño; el riesgo de abuso es nulo para la persona y la revocación individual no aporta. La rotación por `kid` cubre la filtración de la clave.

## 6. Condición de cambio

Se reabre si un proveedor exige otro formato o un vencimiento mayor, si se agrega un tipo de correo cuya baja tenga efectos distintos de desactivar el envío, o si aparece abuso medido (bajas no reconocidas por las personas). La reabre el arquitecto.

## 7. Verificación

`UnsubscribeTokenTest` (firma, vencimiento, `kid` desconocido, alteración de un byte), `OneClickUnsubscribeApiTest` (POST sin *cookies* dos veces → 204; `GET` sin efecto), `EmailComposerTest` (cabeceras solo en tipos opcionales); arnés de contratos con el esquema nuevo; prueba en `prod` con un cliente real (EV en LOTE-F4-04).
