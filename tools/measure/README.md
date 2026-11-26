# tools/measure

Arneses de medición de F1 (PV-01 preliminar y CP en la nube). Salida resumida; crudos en `<out-root>/` (por defecto el directorio temporal).

- `measurelib/`: estadística (Wilson, bootstrap por bloques), NTP, cliente de la API, registros por salto, flota emulada (`fleet_runner.py`), carga de control, receptor del navegador, siembra local y autoprueba (`selftest.py`).
- `pv01/run_pv01.py`: una corrida de PV-01 (`--cfg A|B --run k --mode local|prod`); `pv01/analyze.py`: tabla y Figuras 4.2 y 4.3.
- `cp-f1/`: `cp04.py`, `cp15.py`, `cp16.py`, `cp18.py`, `cp19.py`, `rnf06.py`; cada uno con `--selftest` y su nodo propio en `SPAZIA_CP<NN>_NODE="thing:uuid:space_id"` (04, 15, 16, 18, 06) para correr en paralelo.

Sesión de administrador: `SPAZIA_ADMIN_COOKIE` (valor de la cookie) o `SPAZIA_ADMIN_SESSION` (ruta de un archivo local; no se imprime). El Origin sale de `SPAZIA_BASE_URL` (o `SPAZIA_ALLOWED_ORIGIN`).
Tope por corrida: 10 min (15 solo con `--abs15 --reason`). No ejecutar PV-01 con dos configuraciones a la vez con la misma sesión de usuario (en seco, la segunda corrida simultánea no recibió eventos; causa [NO VERIFICADO], quizá un flujo SSE por sesión).
