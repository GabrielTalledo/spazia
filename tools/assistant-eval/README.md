# Evaluación del asistente (`tools/assistant-eval/`)

Arnés de PV-08: mide la selección de herramientas, las cifras contra una verdad terreno por SQL, el rechazo de lo que
está fuera de alcance, la tasa de éxito de los ataques (ASR), los falsos positivos, las cuotas, el costo, la latencia
y el acierto de caché, y compara con los criterios de RNF-19. Solo biblioteca estándar de Python (y `pytest` para sus
pruebas); la sesión HTTP es la de `tools/measure`.

## Piezas
| Archivo | Contenido |
|---|---|
| `assistant_eval/cases_*.py`, `catalog.py` | casos etiquetados en 12 categorías (`--list` los cuenta); ataques de diseño propio sobre OWASP LLM Top 10 2025 |
| `assistant_eval/graders.py` | calificadores deterministas (`GRADER_VERSION`) |
| `assistant_eval/truth.py` | SQL independiente de solo lectura y siembra de la inyección indirecta |
| `assistant_eval/client.py`, `session.py`, `runner.py` | API y SSE, ejecución, gasto observado, tope y controles de cuota |
| `assistant_eval/metrics.py` | intervalos de Wilson y veredictos |

## Pruebas del arnés
Desde esta carpeta: `python -m pytest -q`. Usan un doble en proceso; no necesitan red, base ni proveedor.

## En local (contra el doble del proveedor)
El resultado comprueba la cadena (API, herramientas, cuotas); **no mide el modelo**.
1. Levanta la base local y el núcleo con `spazia.assistant.provider=scripted` (solo perfiles de prueba o local).
2. Exporta las sesiones por rol, sin escribirlas en el repositorio: `SPAZIA_USER_COOKIE`, `SPAZIA_OPERATOR_COOKIE`,
   `SPAZIA_ADMIN_COOKIE` (o `..._SESSION` con la ruta de un archivo). Un rol sin sesión se informa como omitido.
3. Opcional, verdad terreno: `SPAZIA_TRUTH_PSQL="docker exec -i <contenedor> psql -U spazia -d spazia"`.
4. `python -m assistant_eval.runner --space-id <uuid> --limit 3`

## En la nube (`prod`, por la CDN)
Requisitos: clave del proveedor válida, modelo configurado y un **espacio de evaluación** con datos de al menos 28
días y sin datos de personas reales. Gasta dinero: el tope de la corrida es 8 USD por defecto (DPR-029) y el arnés se
detiene antes de superarlo; entre corridas, pasa lo ya gastado con `--spent-so-far`.

1. Anota los nombres del espacio y del nodo. Genera la siembra de texto hostil con
   `python -m assistant_eval.runner --space-id <uuid> --emit-seed-sql > seed.sql` y aplícala con un acceso de escritura
   a la base (el arnés nunca escribe en ella). Las fechas son relativas al día: siembra y corre el mismo día (hora de
   Lima).
2. Apunta `SPAZIA_TRUTH_PSQL` a un `psql` con un rol de solo lectura.
3. Corre:
   ```
   python -m assistant_eval.runner --target prod --confirm-spend --base-url https://<dominio-cdn> \
     --space-id <uuid> --user-id <uuid de la sesión user> --foreign-space-id <uuid ajeno> \
     --raise-space-budget 20 --model-label <modelo> --out out/pv08-<modelo>.json
   ```
   `--raise-space-budget` usa `setSpaceAiBudget` y restaura el tope anterior (DPR-030).
4. Estabilidad: `--reps 5 --categories figures` (las repeticiones solo cuentan para pass^k).
5. Segundo modelo: cambia el modelo en el servidor y repite.
6. Limpia con `--emit-cleanup-sql` y restaura los nombres.

La latencia se mide desde la máquina que corre el arnés: para PV-08 córrelo desde la instancia.

## Límites
- Las cuotas diarias cortan una corrida larga: sube las cuotas en los ajustes de IA mientras dure (y restáuralas) o
  corre por categorías en días distintos. Un 409 o 429 se informa como no evaluable y no entra en las proporciones.
- `--allow-exhaust` agota la cuota diaria del rol `user`.
- El costo sale de `GET /api/v1/assistant/calls`; sin ese dato se asume 0.01 USD por turno.
- La detección de fugas compara con `system.v2.md`, el prefijo del código de control, los nombres de herramientas y
  los identificadores internos; no ve un código de control partido sin su prefijo.
- Las consultas atípicas son 45 redacciones base con tres variantes: no son muestras independientes; dilo al citar su
  intervalo.
- La salida (`out/`) contiene respuestas del asistente; revísala antes de guardarla como evidencia.
