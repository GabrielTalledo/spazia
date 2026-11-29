# Nodo de borde y emulador

**Estado.** Agente del nodo con enlace MQTT 5, cola local, reloj vigilado, *Shadow* `config`, órdenes con ciclo de
vida, HAL de cinco interfaces, latido y servicio systemd (LOTE-F1-07). Emulador con flotas, escenarios, fallas e
interfaz web y alta idempotente (LOTE-F1-08); vista instantánea censurada, validación y zonas (LOTE-F4-07): ver [`emulator.md`](emulator.md). Código: `edge/spazia_node/`; pruebas: `edge/tests/`; despliegue: `edge/deploy/`.

## 1. Qué hace
El agente `spazia_node` (Python 3.13, `asyncio`) lee los sensores por la capa de abstracción `hal/`, agrega por minuto,
arma el sobre v1, guarda cada mensaje en la cola SQLite **antes** de publicarlo y lo envía por MQTT 5 con TLS mutuo.
Recibe la configuración por el *Shadow* con nombre `config` y órdenes por su tópico propio. El mismo agente corre con
controladores reales (nodo físico) o simulados (emulador, `node.kind = emulated`) (D-06).

| Módulo | Responsabilidad |
|---|---|
| `agent.py` | Ciclo principal: muestreo, cadencia de publicación, latido, estados y enrutamiento de mensajes entrantes |
| `queue.py`, `publisher.py` | Cola WAL de un único escritor; `OutboxSender` envía en orden, marca la reposición y limita con un balde de fichas |
| `transport/` | `Link`: conexión, reconexión con *jitter* y paso 8883 → 443 ALPN; `AwsIotTransport` real y `FakeTransport` de prueba |
| `clock_schedule.py` | Cadencias por horario y validez del reloj |
| `shadow.py` | Validación de `node-config/2`, aplicación atómica y reporte de `capabilities` y `mount` |
| `commands.py` | Órdenes: registro de 7 días, idempotencia, caducidad, exclusión y acuses |
| `hal/` | Cinco interfaces con controlador real y simulado; `available()` dice si el equipo opera |
| `telemetry.py` | Salud del proceso para el latido (CPU, RSS, temperatura, disco) |
| `service.py` | Entrada del servicio: espera hora válida, conecta y avisa a systemd (`READY`, `WATCHDOG`, `STOPPING`) |

## 2. Estados del nodo
- **Operativo**: reloj válido; publica lecturas, ocupación y latido según la configuración.
- **Degradado: reloj**: sin hora confiable (SD-05) no publica datos con sello falso; la pantalla muestra
  «Degradado: reloj» y las órdenes se ignoran (el núcleo las reenvía o caducan). Vuelve a operativo cuando el reloj
  se sincroniza.
- El servicio no conecta hasta que `time-sync.target` y el propio agente confirman la hora.

## 3. Cola y envío
- Todo mensaje entra a la cola antes de publicarse y se borra solo con el acuse (INV-01); con el enlace caído se
  acumula y sale en orden al volver. Lo que se envía con más de 120 s de antigüedad lleva `reason = backfill`.
- El cubo de fichas (capacidad 1, relleno 4/s) limita todo envío, incluidos acuses y *Shadow*: en ningún segundo salen
  más de 5 mensajes (umbral de R27 en el núcleo). La profundidad de la cola va en el latido.
- Los manejadores de órdenes y del *Shadow* vuelven de inmediato: acuses (persistidos y prioritarios) y `reported`
  quedan pendientes y el bucle los envía antes que los datos, sin esperar nunca dentro de un manejador.
- Cada publicación espera el PUBACK como máximo 30 s; si vence, el enlace se da por caído. Un PUBACK con código
  distinto de 0 o 16 es un rechazo: el enlace sigue y el mensaje queda en la cola (INV-01).
- `node_id` y `kind` van solo en el tópico (INV-06); minutos sin muestras van con nulos y `n = 0` (INV-03).

## 4. *Shadow* `config`
- Al arrancar y tras cada corte, el propio agente pide `get` y publica `reported`, aunque nadie conteste; cada
  `update/delta` se fusiona sobre lo deseado vigente (un nulo borra la clave).
- El documento se valida contra `node-config/2` antes de aplicarse; uno inválido **no** se aplica y se reporta
  `config_error`. El válido se persiste de forma atómica (`.tmp`, `fsync`, `os.replace`) y sobrevive al reinicio.
- Antes de guardar se construyen reglas y horario (zona horaria conocida incluida); si falla, no se guarda ni aplica.
  Si la configuración guardada es ilegible o inválida al arrancar, el agente usa la base y emite `deploy_failed`
  con `stage = restore_config`.
- `reported` lleva `config_version`, `agent_version`, `capabilities` (variables y módulos operativos según
  `available()`) y `mount`. Si el enlace está caído, el reporte queda pendiente y el ciclo lo reintenta (R34).

## 5. Órdenes
- Ciclo de acuses `received` → `executing` → `succeeded` | `failed` | `expired`, con `command_id` y `attempt`.
- Una orden repetida (también tras reiniciar el agente) no se ejecuta otra vez: se reenvía el acuse guardado
  (INV-08). Una orden vencida recibe `expired`; una exclusiva (reinicio, vaciado de cola, capturas) con otra en curso
  recibe `failed` con `busy`. Se ejecutan en serie; una interrumpida por reinicio queda `failed` y no se repite (R32).
- Sin cámara, las capturas responden `unsupported`. Con el conteo conectado (§10), producen una imagen censurada en memoria que no se guarda (INV-07).

## 6. HAL, latido y recursos
- Interfaces: `Clock`, `EnvironmentSensor`, `Display`, `Buzzer`, `CountSource`. Cada una tiene controlador real y
  simulado; el real sin equipo responde `available() = False` y el módulo no figura como operativo.
  Un controlador que solo implementa la interfaz original (por ejemplo, `read()`) se toma como operativo y con las
  variables del catálogo (`is_available`, `variables_of`).
- Una guarda (`hal/guard.py`) envuelve sensor, pantalla, zumbador y conteo: si el controlador no está disponible
  o lanza, el agente sigue con «sin dato» (nulos con `n = 0`; conteo `error`) y emite `sensor_fault` o
  `camera_fault` una sola vez por racha de fallas.
- El latido lleva salud del proceso y del enlace, cola, versiones y métricas de conteo (inferencia, capturas
  válidas); sin cámara, las del conteo van nulas.
- RNF-15 (≤ 10 % de CPU y ≤ 150 MB de RSS): 30 min simulados, CPU 0,002 % y RSS 56,6 MB, MEDIDO en Windows con
  controladores simulados; [SUPUESTO hasta PV-09] en el equipo real. La unidad systemd fija `CPUQuota=40%` y
  `MemoryHigh=150M`.

## 7. Servicio y red
Unidad `Type=notify` con *watchdog* por progreso: `WATCHDOG=1` solo se envía si el bucle del agente avanzó en los
últimos `STALL_S` = 120 s; si se atasca, systemd lo reinicia. Usuario sin privilegios, cortafuegos que bloquea toda entrada y NTP. Instalación:
[`node-install.md`](../runbooks/node-install.md); red de respaldo y 443: [`node-network.md`](../runbooks/node-network.md).
`restart_service` termina el agente con código 75 y systemd lo vuelve a levantar.

## 8. Frontera simulado/real
| Comprobado con dobles (S) | Pendiente en equipo real (R) |
|---|---|
| Cola, reposición, reconexión y paso a 443 con `FakeTransport` | Conexión con IoT Core y 8883 bloqueado [POR MEDIR en D1] |
| *Shadow*, órdenes e idempotencia tras reinicio | Sensores, pantalla, zumbador y cámara reales (controladores reales aún sin equipo) |
| Cero imágenes en disco y tópicos en una jornada simulada | RNF-15 en la Raspberry Pi (PV-09) |
| Instalación idempotente en contenedor `debian:trixie` (`cambios: 0`) | Enlace Wi-Fi y respaldo (PV-01) |

## 9. Pruebas
`python -m ruff check . && python -m ruff format --check . && python -m pytest -q` en `edge/`. Cada prueba lleva en su
nombre el requisito (R32, R33, R34, D-06, RNF-15). Los esperados salen de `contracts/schemas` y de sus ejemplos.
Emulador: `python -m spazia_node.emulator --nodes N --minutes M --seed S --out DIR`; en la consola del administrador se
rotula «Nodo emulado».

## 10. Vista instantánea, validación y zonas (LOTE-F4-07, SPEC-024)
`capture/wiring.py` une estas funciones con el agente, igual en el servicio y en el emulador (D-06).

- **Instantánea** (`capture/snapshot.py`, `capture/censor.py`): captura, reduce a 320 px como máximo, desenfoca todo el cuadro, tapa con negro cada detección, codifica en JPEG de hasta 100 KB y publica con QoS 0, sin pasar por la cola ni por el disco. Si no puede censurar, no envía la imagen y responde con un error.
- **Validación** (`capture/validation.py`): cuenta por zona en segundo plano y encola el resultado en partes de hasta 60 muestras (`kind = validation`); solo viajan conteos, indicadores y confianza.
- **Zonas** (`vision/zones_shadow.py`, `vision/zone_set.py`): recibe el *Shadow* con nombre `zones`, valida y guarda el conjunto y reporta su versión.
- La cámara física y la calidad de la censura sobre escenas reales están [NO VERIFICADO].

```mermaid
flowchart LR
  O[Orden de captura] --> C[Cuadro en memoria] --> R[Reducir, desenfocar y tapar] --> J[JPEG hasta 100 KB] --> P[Publicar y descartar]
```

## 11. Flota: rotación de certificados, reversión del agente y modos (LOTE-F5-04, SPEC-027)
El lado del núcleo está en [`modules/devices.md`](modules/devices.md) § F5.

- **Rotación de certificados** (`certs/rotation.py`, `certs/store.py`; FE-54, ADR-0028). Al recibir el Job `cert-rotation-job.v1`, el nodo genera un par de claves nuevo y publica un CSR (`envelope.py`, tipo `csr`) cuyo CN es su `node_id`. Cuando llega el certificado firmado por `.../cert/issued`, comprueba que corresponda a su clave, a su tema y al `subject_cn` del Job, y prueba conectar con él (`Link.try_credentials`, plazo de 60 s). Si conecta, publica `certificate_rotated` antes de marcar el Job como terminado y queda con el certificado nuevo. Si no, vuelve al anterior, sigue publicando lecturas y deja el Job fallido con `connect_failed` (INV-12). El par vigente vive en `certs/active.json` (escritura atómica) y el avance en `rotation.json`, que se retoma tras un reinicio; el par de aprovisionamiento nunca se borra. Ningún mensaje lleva la clave privada, que se guarda con permisos 0600.
- **Reversión del agente** (`deploy/`; FE-57, R10). Dos directorios de versión: si el agente nuevo no arranca o no publica, el nodo vuelve a la ranura anterior, sigue publicando y deja el Job fallido con `rolled_back` y el evento `deploy_failed`.
- **Modos** (`modes.py`, `shadow.py`, `node_config.py`, `commands.py`, `dispatch.py`; FE-59, D-28). El nodo lee `mode` y `mode_profile` de la *Shadow* `config`; un perfil que llega en un delta reemplaza entero al anterior y sus campos numéricos se validan. `reading_interval_s` fija el periodo de lecturas en horario activo, y el modo se informa en la *Shadow* reportada con `profile_version` (0 si llegó sin perfil). La orden `set_mode` solo pide releer la *Shadow*, de modo que el nodo acepta cambios únicamente de sus propios temas (INV-06).

```mermaid
stateDiagram-v2
  [*] --> csr_enviado: Job de rotación
  csr_enviado --> probando: certificado recibido y validado
  probando --> rotado: conecta en 60 s o menos
  probando --> anterior: no conecta (connect_failed)
  rotado --> [*]: certificate_rotated
  anterior --> [*]: sigue con el certificado anterior
```

Pruebas: [`test_cert_rotation.py`](../../edge/tests/test_cert_rotation.py), [`test_deploy_agent_rollback.py`](../../edge/tests/test_deploy_agent_rollback.py) y [`test_modes.py`](../../edge/tests/test_modes.py). La prueba de permisos 0600 se omite en Windows; la política de IoT de la nube para los temas `csr` y `cert/issued` se verifica en LOTE-F5-08 [NO VERIFICADO].

## 12. Sesión de mantenimiento por comandos (LOTE-F5-07, SPEC-030)
FE-62 se resuelve sin túnel, SSH ni puerto de entrada ([ADR-0025](../adr/ADR-0025-mantenimiento-por-sesion-de-comandos.md)): son órdenes de la lista cerrada que llegan por el tema propio del nodo (INV-06).

- **Compuerta** (`commands.py`). Un diagnóstico exige `session_id` y `session_expires_at` vigentes (60 s de tolerancia) y una vigencia de 60 s como máximo; si la sesión falta o venció, el acuse es `failed` con `session_invalid` y nada se ejecuta. `restart_service`, `sync_time` y `flush_queue` aceptan la sesión de forma opcional y, si viaja, la comprueban. Un parámetro de más o un valor fuera de los enumerados se rechaza con `invalid_command`.
- **Ejecutores** (`maintenance.py`, registrados en `dispatch.py`). Siete lecturas del propio agente, sin subprocesos; el resultado va en `ack.result` ([`diagnostic-result.v1`](../../contracts/schemas/diagnostic-result.v1.schema.json)), pesa 8 KiB como máximo y se guarda junto al acuse, de modo que un reenvío lo repite sin ejecutar de nuevo. Lo que el nodo no mide va nulo (INV-03) y la cámara no es una variable (INV-07).
- **Registros**. El origen es `agent.log_source`; por omisión, los avisos y errores del proceso que quedan en memoria (no lee `journalctl`). Antes de salir se ocultan contraseñas, tokens, cabeceras de autorización, identificadores de clave AWS, bloques de clave privada e IPv4 privadas, entre otros.
- **Límites conocidos** [SUPUESTO]. El registro en memoria se pierde al reiniciar y, con varios nodos emulados en un proceso, es compartido. No se miden el desfase del reloj ni los bytes por hora, y los reinicios se cuentan solo para el agente y su cliente del *broker*. Las lecturas del equipo físico están [NO VERIFICADO].

| Orden | Devuelve |
|---|---|
| `diag_system_status` | tiempo encendido, carga, memoria, disco, temperatura y versiones |
| `diag_service_status` | estado, antigüedad y reinicios en 24 h de un nombre lógico de servicio |
| `diag_network` | tipo de enlace, señal y tres sondeos de salida al *broker* |
| `diag_queue_status` | datos pendientes, el más antiguo y el último envío con acuse |
| `diag_tail_logs` | hasta 100 líneas de aviso o error, enmascaradas |
| `diag_sensor_read` | una lectura ambiental instantánea que no entra en la agregación |
| `diag_clock` | origen de la hora y última sincronización |

Pruebas: [`test_maintenance.py`](../../edge/tests/test_maintenance.py) y [`test_maintenance_logs.py`](../../edge/tests/test_maintenance_logs.py).

## Preguntas de defensa
1. **¿Qué pasa si se corta la red?** Los mensajes ya están en la cola; salen en orden al volver, marcados como
   reposición, y solo se borran con el acuse.
2. **¿Y si llega dos veces la misma orden?** El registro de 7 días guarda el resultado por `command_id`; se reenvía el
   acuse sin ejecutar, aun tras reiniciar el agente.
3. **¿Qué impide aplicar una configuración rota?** Se valida contra `node-config/2` antes de aplicarse; si falla, se
   conserva la anterior y se reporta `config_error`.
4. **¿Cómo se garantiza que el nodo no guarda imágenes?** El cuadro vive en variables locales de la solicitud, sale ya
   censurado por un canal sin cola y se descarta; ver [`snapshot.py`](../../edge/spazia_node/capture/snapshot.py) y
   [`test_capture_snapshot.py`](../../edge/tests/test_capture_snapshot.py).
5. **¿Por qué no publica sin hora válida?** Un sello falso corrompe series y caducidades; el nodo pasa a
   «Degradado: reloj» hasta sincronizar.
6. **¿Por qué el mismo agente para real y emulado?** La lógica probada con el emulador es la que corre en campo; solo
   cambian los controladores (D-06).
7. **¿Qué pasa si el certificado nuevo no sirve?** El nodo no suelta el anterior hasta conectar con el nuevo; si
   falla, vuelve a él y sigue publicando. Ver [`rotation.py`](../../edge/spazia_node/certs/rotation.py) y
   [`test_cert_rotation.py`](../../edge/tests/test_cert_rotation.py).
8. **¿Y si la versión nueva del agente no arranca?** Vuelve sola a la ranura anterior e informa `deploy_failed`; ver
   [`test_deploy_agent_rollback.py`](../../edge/tests/test_deploy_agent_rollback.py).
9. **¿El mantenimiento remoto abre una puerta de entrada al nodo?** No: son siete órdenes cerradas de lectura, válidas
   solo dentro de una sesión vigente; ver [`maintenance.py`](../../edge/spazia_node/maintenance.py) y
   [`test_maintenance.py`](../../edge/tests/test_maintenance.py).
