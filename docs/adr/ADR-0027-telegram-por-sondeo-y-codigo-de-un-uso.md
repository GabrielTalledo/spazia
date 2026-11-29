---
status: "proposed"
date: 2026-11-29
decision-makers: arquitecto de Spazia
consulted: seguridad, dev-core, dev-infra, qa
informed: tesista
---

# ADR-0027 · Telegram por sondeo programado y vínculo con código de un uso

Registra cómo entra y sale el canal Telegram opcional de los operadores (FE-37) y cómo se vincula un chat a una cuenta. Toca D-16, D-17, SD-15, AA-09, NE-06, DLT-015 y SPEC-026 (R13–R17). No cambia el QUÉ: Telegram ya es canal opcional en D-17 y SD-15.

## 1. Contexto

FE-37 pide alertas por Telegram «solo si el operador lo vincula; sin datos personales en el mensaje». Hay dos problemas: cómo recibe el núcleo lo que el operador escribe al bot (para vincular) y cómo se prueba que un chat pertenece a una cuenta. Restricciones: prod se enciende por ventanas (ADR-0006) y el origen del núcleo no tiene dominio propio (ADR-0007), así que un *webhook* público con TLS válido no está disponible siempre; presupuesto de 100 USD/mes (RNF-11); el *token* del bot lo carga el tesista en SSM (AA-09) y nunca entra al chat ni a registros. Sin decisión, LOTE-F5-03 no puede cerrar el contrato de `telegram_link`.

## 2. Opciones

| Opción | Descripción | Ventajas | Desventajas |
|---|---|---|---|
| A | Sondeo `getUpdates` desde una tarea programada `telegram_poll` (D-16) y código de un uso por enlace profundo `t.me/<bot>?start=<código>` | Sin punto de entrada público; funciona con prod apagado (Telegram retiene las actualizaciones hasta 24 h [NO VERIFICADO, lo confirma el investigador de LOTE-F5-01]); reutiliza el planificador con `SKIP LOCKED`; costo nulo | Latencia de vínculo de hasta un intervalo (1 min [SUPUESTO]); una tarea más |
| B | *Webhook* `setWebhook` hacia el núcleo | Vínculo inmediato | Exige URL HTTPS pública estable y certificado; con prod apagado se pierden o reintentan; superficie de ataque nueva |
| C | *Webhook* hacia una función sin servidor que escribe en una cola | Siempre disponible | Recurso de nube nuevo, IAM y costo; complejidad desproporcionada para un canal opcional de baja prioridad (N4) |
| D | Vincular por número de teléfono o por *Login Widget* | Sin código | El teléfono es dato personal (contra FE-37); el *widget* exige dominio verificado |
| E | No cambiar nada (sin Telegram) | Cero trabajo | Deja FE-37 sin hacer; contra CONSTITUCIÓN 3 |

## 3. Decisión

Opción A. El `operator` pide un código (10 caracteres base32 de Crockford, ~50 bits, vence a los 10 min, uno vigente por usuario, se guarda solo su SHA-256); abre el enlace profundo y el bot recibe `/start <código>`. La tarea global `telegram_poll` llama a `getUpdates` con el último `update_id` confirmado (`telegram_poll_state`), consume el código si existe y está vigente, guarda `telegram_link(app_user_id, chat_id)` y confirma en el chat sin datos personales. El envío es una implementación de `NotificationChannel` (`notification.api.TelegramChannel`): solo alertas de espacios asignados, un mensaje por episodio, con título de la alerta, nombre del espacio y enlace, respetando silencio y reglas de DLT-015. El interruptor `telegram` apaga el canal. Criterio ganador: coherencia con el planificador existente, cero superficie pública nueva y costo nulo.

## 4. Consecuencias

- **Buenas.** Sin entrada pública; las caídas o ventanas apagadas no pierden vínculos dentro de la retención; el código no revela nada si se filtra después de usarse; el canal es reemplazable por el puerto.
- **Malas.** Vínculo con hasta 1 min de retraso; el núcleo necesita salida HTTPS a `api.telegram.org` [NO VERIFICADO en la instancia actual]; el `chat_id` es un dato que permite contactar a la persona y se trata como personal (se borra al desvincular y en la supresión ARCO).
- **Obligaciones.** `spazia-api` 1.16.0 (`telegram-link`, `switch_key` `telegram`, `kind` `telegram_poll`); migración de `notification` (`telegram_link`, `telegram_link_code`, `telegram_poll_state`, canal `telegram`); parámetro SSM `/tesis-spazia/prod/telegram/token` declarado en la IaC sin valor; patrón del *token* en `scripts/ci/test_secret_patterns.py`; página `docs/guide/modules/notification.md`; aviso de privacidad actualizado.

## 5. Mejor argumento en contra

«El sondeo cada minuto gasta llamadas y CPU aunque nadie vincule nada; un *webhook* es la forma recomendada por Telegram.» Respuesta: con un intervalo de 1 min y una espera de sondeo largo de hasta 20 s el costo es despreciable (ESTIMADO: 1 440 llamadas/día, sin cargo); el *webhook* exige una URL pública estable que la arquitectura de ventanas no ofrece. Además, solo los vínculos entran por sondeo: el envío de alertas es saliente y no depende de él. La respuesta es fuerte mientras prod siga por ventanas.

## 6. Condición de cambio

Se reabre si (a) prod queda encendido 24/7 con dominio y TLS propio, (b) el sondeo falla más de 6 ventanas seguidas en una semana, (c) Telegram cambia la retención o los límites de `getUpdates`, o (d) se pide Telegram para `user`. La reabre el arquitecto por `procesos/cambio.md`.

## 7. Verificación

- Pruebas de módulo con el doble de `TelegramChannel` y un cliente HTTP falso de la API del bot: código reutilizado o vencido no vincula; sin vínculo no se envía; texto sin nombre, correo ni teléfono; dos alarmas del mismo episodio → un mensaje (SPEC-026 R13–R16).
- `python -X utf8 scripts/ci/test_secret_patterns.py` con el patrón del *token*; búsqueda del *token* en registros tras un sondeo: 0 coincidencias (R17).
- Humo real en LOTE-F5-08 con el bot del tesista (AA-09): vínculo y alerta recibida; fila EV de FE-37.
