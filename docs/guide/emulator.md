# Emulador de nodos

**Estado.** Línea de comandos, flota de 1 a 50 nodos, cinco escenarios, siete fallas, reloj acelerado, reenvío
histórico, sumidero local e interfaz web: implementados y probados con dobles (LOTE-F1-08). El alta de nodos en la
nube y la corrida de 30 min contra IoT Core siguen [NO VERIFICADO] hasta la ventana de `prod` (tarea 9). Código:
`edge/spazia_node/emulator/`, `edge/spazia_node/transport/emulation.py` y `local_queue.py`; alta:
`scripts/provision-node`; pruebas: `edge/tests/test_emulator_*.py` y `scripts/test_provision_node.py`.

## 1. Qué hace y por qué
Corre el **mismo agente** del nodo real (D-06) con controladores simulados, una instancia por nodo emulado, todas en un
proceso `asyncio`. Sirve para ejercitar escalabilidad y resiliencia sin equipos: cada nodo publica por el transporte y
la cola locales reales del agente; el emulador solo sustituye sensores, conteo, pantalla y reloj, y envuelve el
publicador para inyectar fallas. Así, lo que se prueba es la lógica que corre en campo. Más de 50 nodos se rechaza con
un mensaje que remite al generador de carga sin interfaz (DLT-012), fuera de este lote.

| Archivo | Responsabilidad |
|---|---|
| `emulator/cli.py` | Argumentos, validación y mensajes de error; despacha a la flota o a la interfaz |
| `emulator/fleet.py` | `FleetSettings`, hasta 50 nodos, elección del sumidero y del inicio del reloj |
| `emulator/node.py` | Un nodo emulado: agente más controladores simulados y su reloj |
| `emulator/scenarios.py` | Perfiles de escenario (desplazamientos sobre la serie sembrada) |
| `emulator/faults.py` | Especificación de fallas, ventanas, reloj y sensor defectuosos |
| `transport/emulation.py` | `FaultyPublisher` (desconexión, duplicados, ráfaga), `BackfillPublisher`, `RatePublisher` |
| `transport/local_queue.py` | Sumidero a la cola local con el cuerpo de la regla de ingesta |
| `emulator/ui/` | Servidor `aiohttp`, control de flota y página estática (HTML, CSS y JS sin CDN) |

## 2. Cómo fluye
```mermaid
flowchart LR
  CLI[cli.py / interfaz] --> F[fleet.py: N nodos]
  F --> N[EmulatedNode: agente + HAL simulado]
  S[scenarios] --> N
  N --> FP[FaultyPublisher]
  FP --> BP[BackfillPublisher opcional]
  BP --> R[RatePublisher opcional]
  R --> K{sumidero}
  K -->|file| J[emu-node-NN.jsonl]
  K -->|local-queue| Q[cola local SQS]
```
El agente guarda cada mensaje en su cola SQLite antes de publicar (INV-01); el publicador envuelto decide si lo
entrega. Una falla de transporte no se salta al agente: el mensaje queda en la cola local y sale en orden al volver.

## 3. Escenarios
Perfiles fijos que desplazan la serie del controlador sembrado: la misma semilla y el mismo escenario reproducen la
misma serie (DLT-022). Los valores son [SUPUESTO] de LOTE-F1-08 (el diseño solo nombra los escenarios).

| Escenario | Temperatura | Humedad relativa | Índice UV | Conteo |
|---|---|---|---|---|
| `normal_day` (por defecto) | 0 | 0 | 0 | × 1,0 |
| `heat_wave` | +4,0 °C | −8,0 puntos | +1,0 | × 1,0 |
| `occupancy_peak` | 0 | 0 | 0 | × 1,8 |
| `event` | +1,0 °C | 0 | 0 | × 2,2 |
| `overcast` | −2,0 °C | +10,0 puntos | −2,5 | × 1,0 |

La tabla muestra que cada escenario cambia pocas variables, de modo que el efecto sea atribuible a una sola causa.

## 4. Fallas
`--fault KIND[:node=N][:start=M][:duration=M][:rate=R][:offset_s=S]`, repetible. `node` es base 1 (sin él, toda la
flota); `start` y `duration` están en minutos del reloj del emulador (duración por defecto 1 min). Al terminar la
ventana todo vuelve a la normalidad.

| `KIND` | Capa | Efecto observable |
|---|---|---|
| `disconnect` | transporte | No se entrega ni se acusa; la cola local retiene y entrega en orden al volver |
| `duplicates` | transporte | Cada mensaje se publica dos veces con el mismo `msg_id` |
| `burst` | transporte | Copias válidas con `msg_id` nuevo a `rate` mensajes/s (10 por defecto [SUPUESTO]), sin cubo de fichas: ejercita la cuarentena (INV-15) |
| `gaps` | muestreo | Se omiten los minutos de la ventana |
| `nulls` | sensor | `temperature` y `uv_index` sin dato (`n = 0`); la humedad sigue |
| `sensor_failure` | sensor | El equipo no responde: todas las variables con `n = 0` y el agente emite el evento de falla |
| `clock_skew` | reloj | La hora del agente se desplaza `offset_s` s (300 por defecto), y con ella `sent_at` |

## 5. Reloj, histórico y sumidero
- `--speed F` (1 a 60): acelera el reloj en modo archivo y cola local; sin la opción no hay espera. Una corrida de 5 h
  a 60× dura 5 min [CALCULADO: 300 min ÷ 60].
- Con destino real, `sent_at` usa siempre el reloj real (1×): un reloj acelerado haría que el núcleo marcara
  `ts_skewed` (03 D-05). Por eso la cola local fuerza `sent_at` real.
- `--backfill DAYS` sustituye a `--minutes`: genera minutos pasados (`ts` ≤ ahora) con `reason = backfill` en lecturas
  y conteos, a ≤ 4 msg/s por nodo, 20 % bajo el límite de 5 msg/s (DLT-028) [SUPUESTO: margen].
- `--sink local-queue --queue-url URL` escribe en la cola local el mismo cuerpo que produce la regla de ingesta
  (`SELECT *, topic(2) AS node_id, topic(3) AS kind, timestamp() AS received_at`), con `received_at` en milisegundos,
  para correr la cadena completa sin nube. Solo existe en el emulador. `--node-ids a,b,c` sustituye `emu-node-NN`.
- **Etiqueta DLT-022.** Toda cifra de estas corridas se rotula «MEDIDO (reloj acelerado, datos sintéticos)» y lleva
  fila EV-###; sin fila no entra a la monografía.

## 6. Interfaz web
`python -m spazia_node.emulator --ui` sirve la interfaz desde el propio proceso (`aiohttp`, WebSocket) y escucha en
`127.0.0.1` salvo `--bind` explícito. Al arrancar imprime `http://127.0.0.1:PUERTO/?token=…`; el *token* es aleatorio por
arranque y sin él toda ruta, incluida `/`, responde 401 (defensa contra otras páginas locales) [SUPUESTO]. La interfaz
arranca acelerada a 60× (1× con cola local).

| Ruta | Efecto |
|---|---|
| `POST /api/fleet {nodes, scenario?, seed?}` | Crea la flota (201); fuera de 1 a 50, 422 con mensaje |
| `GET /api/fleet` | Nodos con su estado (`connected` o `disconnected`), velocidad y escenario |
| `POST /api/speed {factor}` · `POST /api/scenario {scenario}` | Cambian reloj y escenario en caliente |
| `POST /api/faults {kind, node, start_s, duration_s}` | Inyecta una falla (202); tiempos en segundos |
| `GET /ws` | Tramas JSON: `display` (128 × 64, 1024 bytes en base64, réplica de la pantalla OLED) y `state` (cambio de enlace) |

Muestra alias y nombres de espacio, nunca identificadores internos; «Nodo emulado» es el único rótulo de emulación.
La consola del administrador la enlazará con `SPAZIA_EMULATOR_UI_URL` (LOTE-F1-10).

## 7. Invariantes y decisiones
- INV-01: toda falla de entrega deja el mensaje en la cola del agente. INV-06: `node_id` solo en el tópico y, con la cola
  local, añadido por la regla. INV-15: `burst` ejercita la cuarentena del núcleo.
- Decisión: la interfaz vive en el emulador y no en el núcleo, para no llevar a `prod` un control de flota que no es del
  producto. Decisión: las fallas envuelven el publicador, el sensor o el reloj, nunca al agente.

## 8. Alta de nodos
`scripts/provision-node` crea el *Thing*, el certificado y la asignación de forma idempotente; procedimiento en
[`node-provisioning.md`](../runbooks/node-provisioning.md).

## Preguntas de defensa
1. **¿Por qué el emulador es creíble?** Porque ejecuta el mismo agente, cola y envoltura que el nodo real; solo cambian
   los controladores (`edge/spazia_node/emulator/node.py`).
2. **¿Cómo se prueba la cuarentena sin red?** La falla `burst` publica sin cubo de fichas por encima de 5 msg/s
   (`transport/emulation.py`, `FaultyPublisher.burst`).
3. **¿Por qué el reloj acelerado no falsea `sent_at`?** Con cola local el sello usa el reloj real
   (`transport/local_queue.py`); si no, el núcleo marcaría `ts_skewed`.
4. **¿Es reproducible una corrida?** Sí: misma semilla y escenario, misma serie (`emulator/scenarios.py`).
5. **¿Qué impide usar la interfaz desde otra página?** Escucha en `127.0.0.1` y exige el *token* en cada petición
   (`emulator/ui/server.py`, `require_token`).
