# Borde (`edge/`)

Agente que corre en el nodo de campo y su emulador.

- `spazia_node/`: agente del nodo (Python, `asyncio`, cola local con SQLite en modo WAL, MQTT 5 con TLS mutuo).
- Controladores reales para el nodo físico y controladores simulados para el emulador, con la misma lógica de agente.
- Emulador con interfaz web: flotas de 1 a 50 nodos, escenarios, fallas, reloj acelerado y reenvío de histórico.

**Estado.** Agente con MQTT 5, cola local, *Shadow* `config`, órdenes, HAL de cinco interfaces, latido y servicio
systemd (LOTE-F1-07); emulador por línea de comandos y por interfaz web, con alta idempotente de nodos
(`scripts/provision-node`, LOTE-F1-08). Alta en `prod` [NO VERIFICADO].

## Emulador

```
python -m spazia_node.emulator --nodes 3 --minutes 5 --out out/
python -m spazia_node.emulator --ui
```

| Opción | Efecto |
|---|---|
| `--nodes N` | Nodos de 1 a 50 (3 por defecto); fuera de rango, error |
| `--minutes M` | Minutos emulados (5 por defecto) |
| `--seed S` | Semilla; misma semilla y escenario, misma serie (1 por defecto) |
| `--out DIR` | Salida: un `emu-node-NN.jsonl` por nodo (`out` por defecto) |
| `--scenario E` | `normal_day`, `heat_wave`, `occupancy_peak`, `event` u `overcast` |
| `--fault KIND[:node=N][:start=M][:duration=M][:rate=R][:offset_s=S]` | Falla, repetible: `disconnect`, `duplicates`, `gaps`, `nulls`, `clock_skew`, `burst`, `sensor_failure` |
| `--speed F` | Reloj a F× (1 a 60) en modo archivo y cola local; sin la opción no hay espera |
| `--backfill DAYS` | Reenvío histórico (`reason = backfill`, ≤ 4 msg/s por nodo); sustituye a `--minutes` |
| `--sink file\|local-queue` | Destino: archivo o cola local (por defecto `file`); `local-queue` exige `--queue-url URL` |
| `--node-ids a,b,c` | Identificadores de nodo en lugar de `emu-node-NN` |
| `--continuous` | Sin fin y en tiempo real; el índice UV sigue la hora local (cero de noche) |
| `--ui` | Interfaz web; imprime `http://127.0.0.1:PUERTO/?token=…` |
| `--port P` | Puerto de la interfaz (0 elige uno libre) |
| `--bind ADDR` | Dirección de escucha (`127.0.0.1` por defecto; otra solo de forma explícita) |

Toda cifra de las corridas con reloj acelerado se rotula «MEDIDO (reloj acelerado, datos sintéticos)». Guía:
`docs/guide/emulator.md`; alta de nodos: `docs/runbooks/node-provisioning.md`.

## Pruebas

`python -m ruff check . && python -m ruff format --check . && python -m pytest -q`
