---
status: "proposed"
date: 2026-11-26
decision-makers: arquitecto de Spazia
consulted: implementador de notification, seguridad
informed: tesista
---

# ADR-0016 · Puerto de correo con presupuesto diario, espera por presupuesto y proveedor intercambiable

Fija cómo `notification` envía correo sin superar el tope diario del proveedor ni perder avisos. Toca D-17 (canales y tope), DLT-015 (correo solo con consentimiento), INV-10 (todo aviso queda en la plataforma), CP-11 y CP-37, RNF-11 (costo) y las acciones del tesista AA-06 (cuenta del proveedor) y DAT-02 (dominio remitente). No cambia el QUÉ: no lleva delta.

## 1. Contexto

El plan gratuito del proveedor de correo limita los envíos por día; superarlo rechaza o cobra. D-17 exige que el aviso no se pierda: si no hay presupuesto, espera y se reintenta dentro de una ventana. El correo es opcional por persona y exige consentimiento registrado (FE-30). La cuenta del proveedor aún no existe (AA-06).

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Puerto `EmailSender` con adaptador HTTP del proveedor (cliente HTTP del JDK), contador diario en `notification_email_budget` y estado `pending_budget` con `retry_until` | Sin SDK; tope atómico en la base; cambiar a SES es otro adaptador | Contador propio que mantener |
| B | SDK de SES (`sesv2`) desde ya | Integra con IAM | Requiere salir del entorno de pruebas de SES y verificar dominio antes de F3 |
| C | SMTP con Jakarta Mail | Estándar | Credenciales SMTP de larga vida; sin control fino de reintentos |
| D | No cambiar: solo plataforma | Cero costo | Incumple D-17 y FE-30 |

## 3. Decisión

Opción A. El envío reserva una unidad con `UPDATE … SET used = used + 1 WHERE day = :hoy AND used < daily_limit` (día civil de Lima); si no hay fila disponible, la notificación pasa a `pending_budget` y se reintenta hasta `retry_until` (24 h, 3 intentos). Sin proveedor configurado (`spazia.notification.email.provider=none`) rige el doble en memoria y el aviso queda solo en la plataforma, que siempre se registra (INV-10). La clave del proveedor vive en SSM y se lee por nombre (`api-key-parameter`), nunca en el repositorio. SES queda como adaptador posterior con `sesv2` del BOM vigente.

## 4. Consecuencias

- **Buenas.** El tope no se rebasa ni con varias instancias; el índice único `uq_notification_alert_recipient_channel` impide duplicar un aviso de alerta por persona y canal (CP-11).
- **Malas.** El contador se purga a los 90 días; una mala configuración del tope frena el correo (se ve en `GET /api/v1/email-budget`).
- **Obligaciones.** Migración `notification/V202611261310`, claves `spazia.notification.*` en `application.yml`, contrato 1.6.0 (preferencias, consentimientos, presupuesto), SPEC de LOTE-F3-04 y aviso de privacidad (FE-94).

## 5. Mejor argumento en contra

«SES es nativo de la nube elegida y no necesita otra cuenta.» Respuesta: SES exige salir del modo de pruebas y un dominio verificado (DAT-02) que aún no existen; el puerto permite cambiar sin tocar el dominio de notificaciones.

## 6. Condición de cambio

Reabrir cuando AA-06 y DAT-02 se completen con SES disponible, si el tope diario MEDIDO se alcanza más de 3 días en un mes o si el proveedor cambia su plan. La reabre el arquitecto con el tesista.

## 7. Verificación

Pruebas de `notification` (LOTE-F3-04): con tope 2 y 3 avisos, el tercero queda `pending_budget` y sale al día siguiente (CP-37); sin consentimiento no se envía correo y el aviso está en la plataforma (DLT-015, INV-10); dos entregas del mismo aviso de alerta chocan con el índice único (CP-11). Fila EV prevista en la compuerta F3.
