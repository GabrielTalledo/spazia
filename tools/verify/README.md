# Verificación (`tools/verify/`)

Guiones en Python estándar, sin dependencias externas. Son neutros: no nombran herramientas ni lugares y no
leen nada del taller salvo, de forma opcional, `.dev/policy/` (ver más abajo).

## Uso

```text
python tools/verify/verify.py quick [--staged]                  # estructura, rutas, pendientes, encabezados, CI
python tools/verify/verify.py full [--staged | --range A..B] [--ci] [--strict]
python tools/verify/verify.py modules [--staged | --range A..B] # módulos con cambios
python tools/verify/verify.py lint [--staged | --range A..B]    # formato y lint de los módulos con proyecto
python tools/verify/verify.py test [--staged | --range A..B]    # pruebas dirigidas de esos módulos
python tools/verify/verify.py controls [--staged | --range A..B] [--message ARCHIVO]
python tools/verify/verify.py check-message ARCHIVO             # formato del mensaje (lo usa commit-msg)
python tools/verify/verify.py range                             # rango que se subiría
python tools/verify/safe_push.py [--remote N] [--check-only]    # los nueve pasos (lo invoca scripts/safe-push.*)
```

Salida: 0 correcto, 1 hallazgos, 2 error de configuración. Los avisos no cambian la salida.

## Archivos

| Archivo | Responsabilidad |
|---|---|
| `verify.py` | Subcomandos; estructura del árbol (06 §3), rutas locales, pendientes sin SPEC, encabezados, tamaño, CI |
| `suite_controls.py` | Controles contra el juego de pruebas: prueba borrada, marca de salto, menos aserciones, expectativa y código a la vez |
| `messages.py` | Formato Conventional Commits del mensaje y línea «Decisión:» exigida por los controles |
| `modules.py` | Módulos con cambios y sus comandos de formato, lint y prueba (solo si existe el proyecto) |
| `safe_push.py` | Pasos 1 a 9 del push seguro y comprobación de la marca que lee el *hook* `pre-push` |
| `gitio.py` | Acceso a Git compartido: lo preparado, un rango, el árbol, diferencias |
| `report.py` | Informe con errores y avisos, y su impresión resumida |

## Comprobaciones de `quick`

Carpetas del árbol inicial presentes y con contenido; ninguna ruta local (del taller) entre lo preparado o
versionado; `TODO` o equivalente sin identificador `SPEC-###`; encabezado de comentario en clases públicas de
Java, módulos de Python y archivos de TypeScript; tamaño de archivos (aviso sobre 300 líneas); nombres de
los escenarios protegidos; acciones de CI con versión fija.

## Controles contra el juego de pruebas

`deleted-test`, `skip-marker`, `fewer-assertions` y `expectation-and-code`. Un caso marcado no bloquea por sí solo:
exige en el mensaje del commit una línea `Decisión:` que cite un ID (`INV|RF|RNF|FE|SPEC|PV|CP|OC-n`). El
*hook* `pre-commit` solo avisa; `commit-msg` y el paso 8 de `safe-push` lo exigen.

## Modos

- Local: lee `.dev/policy/` (lista de términos vetados y extensión de `pre-push`); si falta, falla cerrado.
- `--ci`: no hay `.dev`; se usa solo la lista de secretos y los términos de interfaz.
- `--strict`: una herramienta de módulo ausente (mvn, npm, ruff, tofu, go) es un error y no un aviso.

Extensión local opcional del paso 8: `.dev/policy/pre-push-local.py --range A..B` (salida distinta de 0 = rechazo).

Se ejecuta en los *hooks* `pre-commit`, `commit-msg` y `pre-push` (`.githooks/`), en `scripts/safe-push.*` y en
la CI (`.github/workflows/verify.yml`).
