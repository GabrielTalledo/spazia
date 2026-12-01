# Registro de decisiones de arquitectura (ADR)

Cada decisión que afecta a módulos, contratos, datos, nube o seguridad se registra en un archivo `ADR-####-<tema>.md`, con numeración correlativa, a partir de MADR 4.0. La plantilla es `template.md` y tiene siete apartados: contexto, opciones, decisión, consecuencias, mejor argumento en contra, condición de cambio y verificación.

## Reglas

- ADR-0001 registra el estado vigente de D-01 a D-31 y de los suplementos SD-01 a SD-18; es el punto de partida del registro.
- Todo cambio posterior de una decisión, todo suplemento nuevo y todo delta aceptado que modifique una D-## es una ADR nueva. Una ADR aceptada no se reescribe: se sustituye con otra que la cita y cambia el estado de la anterior a «superseded».
- Cada ADR cita las D-##, SD-##, INV-## y DLT-### que toca, y la evidencia (EV-###) si la hay.
- `docs/architecture/` se actualiza en el mismo *commit* que la ADR y que el cambio que la motiva.
- El proveedor del modelo de lenguaje solo puede nombrarse en las ADR del asistente, en la configuración del adaptador y en el aviso de privacidad.

## Índice

| ADR | Tema | Estado |
|---|---|---|
| [ADR-0001](ADR-0001-estado-vigente-de-las-decisiones.md) | Estado vigente de las decisiones D-01 a D-31 y de los suplementos SD-01 a SD-18 | accepted |
| [ADR-0002](ADR-0002-herramienta-de-migracion.md) | Herramienta y reglas de migración del esquema (Flyway, una migración inicial por módulo) | accepted |
| [ADR-0003](ADR-0003-cadena-de-herramientas-web.md) | Cadena de herramientas de la web con TypeScript 7 (analizador propio y tipos por `npx`) | accepted |
| [ADR-0004](ADR-0004-consumidor-de-cola-y-circuito.md) | Cliente de la cola de ingesta y circuito ante fallas de dependencias | proposed |
| [ADR-0005](ADR-0005-cliente-mqtt5-del-agente.md) | Cliente MQTT 5 del agente `spazia_node` | proposed |
| [ADR-0006](ADR-0006-encendido-de-prod-por-ventanas.md) | Encendido de `prod` por ventanas de prueba | proposed |
| [ADR-0007](ADR-0007-origen-del-nucleo-sin-dominio.md) | Origen del núcleo por IP elástica y HTTP restringido mientras falte el dominio | proposed |
| [ADR-0009](ADR-0009-conexion-y-bootstrap-de-la-base-en-la-nube.md) | Conexión del núcleo a la base de `prod` y *bootstrap* de roles con el usuario administrador | proposed |
| [ADR-0010](ADR-0010-cdn-estable-con-el-entorno-apagado.md) | CDN estable con el entorno apagado (DPR-014) | proposed |
| [ADR-0011](ADR-0011-sesiones-de-prueba-por-orden-operativa.md) | Sesiones de prueba emitidas por una orden operativa, sin ruta HTTP | proposed |
| [ADR-0012](ADR-0012-mapa-base-vectorial-con-respaldo-raster.md) | Mapa base vectorial con respaldo ráster sobre Leaflet y capas por polígono | proposed |
| [ADR-0013](ADR-0013-procesamiento-de-fotos-al-subir.md) | Subida directa de fotos en dos pasos y procesamiento en el núcleo | proposed |
| [ADR-0014](ADR-0014-iot-thing-y-cert-sin-acotar-con-compensacion.md) | `thing/*` y `cert/*` del rol del núcleo: imposibilidad de acotar y compensación (AUD-F1-13) | proposed |
| [ADR-0015](ADR-0015-reportes-pdf-y-excel-en-el-nucleo.md) | Reportes en PDF y exportación a Excel en el núcleo con OpenPDF y fastexcel | proposed |
| [ADR-0016](ADR-0016-puerto-de-correo-con-presupuesto-diario.md) | Puerto de correo con presupuesto diario, espera por presupuesto y proveedor intercambiable | proposed |
| [ADR-0017](ADR-0017-volcado-logico-programado-y-ensayo-de-restauracion.md) | Volcado lógico programado y ensayo de restauración registrado | proposed |
| [ADR-0018](ADR-0018-asistente-puerto-de-modelo-herramientas-y-barreras.md) | Asistente con puerto de modelo propio, herramientas tipadas del servidor y cuatro barreras en capas | proposed |
| [ADR-0019](ADR-0019-controles-de-costo-de-ia.md) | Controles de costo de IA: reserva atómica en PostgreSQL, cuotas por rol independientes de las conversaciones y topes por espacio y plataforma | proposed |
| [ADR-0020](ADR-0020-baja-en-un-clic-con-token-firmado.md) | Baja de correos en un clic con token HMAC firmado y esquema de seguridad propio | proposed |
| [ADR-0021](ADR-0021-api-publica-y-webhooks.md) | API pública con clave por cliente y *webhooks* firmados desde el *outbox* | proposed |
| [ADR-0022](ADR-0022-firma-y-despliegue-de-modelos.md) | Manifiesto Ed25519 con contador monótono y despliegue canario por IoT Jobs | proposed |
| [ADR-0023](ADR-0023-vista-instantanea-efimera.md) | Vista instantánea por cliente MQTT efímero y respuesta HTTP sin persistencia | proposed |
| [ADR-0024](ADR-0024-zonas-validacion-y-canal-efimero-del-conteo.md) | Zonas por *Shadow* propio, validación por la ingesta y canal efímero con Paho y SigV4 | proposed |
| [ADR-0025](ADR-0025-sesion-de-mantenimiento-por-comandos.md) | Sesión de mantenimiento acotada por comandos cerrados, sin túnel ni SSH | proposed |
| [ADR-0026](ADR-0026-fachada-sensorthings-solo-lectura.md) | Fachada OGC SensorThings 1.1 de solo lectura sobre la API pública, apagada por omisión | proposed |
| [ADR-0027](ADR-0027-telegram-por-sondeo-y-codigo-de-un-uso.md) | Canal Telegram por sondeo programado y vínculo con código de un uso | proposed |
| [ADR-0028](ADR-0028-rotacion-de-certificados-con-csr-en-el-nodo.md) | Rotación de certificados con CSR generado en el nodo y firma por el aprovisionador | proposed |
| [ADR-0029](ADR-0029-datos-abiertos-agregados-y-supresion.md) | Datos abiertos agregados a una hora o más con supresión de celdas pequeñas (k = 5) | proposed |
| [ADR-0030](ADR-0030-pronostico-opcional-con-open-meteo.md) | Open-Meteo como fuente del pronóstico del tiempo opcional por espacio | proposed |
| [ADR-0031](ADR-0031-sensorthings-por-nodos-en-ruta-de-la-api.md) | OGC SensorThings 1.1 de solo lectura en `/api/sta/v1.1` con los nodos como Things | proposed |

**Estado.** Registro iniciado; las ADR de cada fase se añaden a la tabla al crearlas.
