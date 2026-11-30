# Atención de alarmas

Las alarmas avisan por correo desde el tema `tesis-spazia-prod-alerts`. La descripción de cada una en AWS dice qué
pasó y qué revisar; aquí está la correspondencia con los requisitos que la originan. En los nombres, `<prefijo>` es
`tesis-spazia-<entorno>`.

## Pasos
1. Abre la alarma en CloudWatch y anota desde cuándo está activa.
2. Sigue la columna «Qué revisar». Si la plataforma está apagada a propósito, las alarmas que dependen de ella no
   deberían activarse: confirma el estado del entorno antes de intervenir.
3. **Comprobación final:** la alarma vuelve a `OK` en su siguiente periodo de evaluación.
4. **Cómo deshacer:** atender una alarma no cambia la infraestructura; lo que se haga (reenvío de mensajes,
   cuarentena, apagado) se deshace con el procedimiento propio de esa acción.

## Correspondencia alarma → requisito

| Alarma | Qué pasó | Qué revisar | Requisito |
|---|---|---|---|
| `<prefijo>-ingest-oldest-age` | Los datos tardan en guardarse | Salud y registros del núcleo | DLT-020, SPEC-007 R11 |
| `<prefijo>-ingest-dlq-not-empty` | Mensajes en la cola de fallidos | [`ingest-dlq-redrive.md`](ingest-dlq-redrive.md) | DLT-020, D-05 |
| `<prefijo>-iot-inbound` (solo con umbral definido) | Tráfico de nodos por encima de lo normal durante 5 min | Consola de dispositivos; [`node-quarantine.md`](node-quarantine.md) | DLT-020, PV-03 |
| `<prefijo>-probe-silence` | La sonda externa no emite latido | Función programada, su calendario y registros | D-19, INV-16 |
| `<prefijo>-probe-unhealthy` | La sonda ve fallas con el entorno encendido | Instancia, base y CDN | SPEC-007 R9 |
| `<prefijo>-window-too-long` | El entorno supera las horas permitidas de encendido | Cerrar la ventana | SPEC-007 R27, INV-15 |
| `<prefijo>-node-quarantine` | Hay nodos en cuarentena por tasa de mensajes | [`node-quarantine.md`](node-quarantine.md) | INV-15, CP-39 |
| `<prefijo>-cpu-credit-balance` (solo con umbral definido) | La instancia puede volverse lenta | Carga y tamaño de la instancia | SPEC-007 R23, DLT-020, D-03 |
| `<prefijo>-backup-failure` | Falló la copia de respaldo de la base | Salida de la orden en Systems Manager | DLT-008 |
| `<prefijo>-backup-missing` | Sin copia correcta en 26 h | Asociación programada y su salida | DLT-008, SR-10 |

Además, la regla de eventos `<prefijo>-iot-update-certificate` avisa al mismo tema si alguien distinto del núcleo
cambia el estado de un certificado de nodo (AUD-F1-13, ADR-0014): confirma que sea un alta autorizada y, si no,
revoca el certificado y revisa los accesos de esa identidad.
