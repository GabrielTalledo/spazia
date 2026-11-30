# SPEC-005 · Esqueletos del núcleo, la web, el nodo y el emulador

| Campo | Valor |
|---|---|
| Fase | F0 (LOTE-F0-06) |
| Estado | borrador |
| FE | FE-96 |
| RF | RF-03 (forma de los mensajes del nodo, vía CP-01) |
| RNF | RNF-17, RNF-18, RNF-22; RS-10 |
| D | D-02, D-06, D-15 |
| INV | INV-03, INV-05, INV-06 |
| PV/CP | CP-01, CP-02 (esqueleto), CP-03 |
| SD | SD-01 (SD-05 queda en F1) |
| Antecedentes medidos | X-24, X-26 |
| Deltas activos | DLT-019, DLT-021, DLT-024 (no aplica al esqueleto: patrones de acceso de F1), DLT-026 (propuesto), DLT-012 (referencia: flotas grandes fuera del emulador) |
| Fuentes leídas íntegras | 03 D-02, D-06, D-15, §13, §13.1, §14; 04 Anexo 04-A CP-01 a CP-03; Anexo A FE-96; 02 RNF-17, RNF-18, RNF-22, RS-10; X-24, X-26; SD-01; 06 §3, §8 y §9 |
| Se apoya en | SPEC-001, SPEC-002 (`contracts/`), SPEC-003 (`docs/architecture/modules.md`), SPEC-004, ADR-0001, ADR-0002, `CONVENCIONES.md`, `docs/architecture/versions.md` |

## 1. Requisitos

### Historias
- Como mantenedor, quiero un núcleo con los 16 módulos y fronteras comprobadas en cada *build*, para que la modularidad sea demostrable (D-02, RS-10).
- Como usuario, quiero una web rápida y accesible con textos en español, para usarla en el móvil al aire libre (D-15, RNF-17, RNF-18).
- Como operador, quiero que el nodo guarde lo que mide aunque se corte la red, para no perder datos (D-06).
- Como tesista, quiero un emulador que produzca mensajes válidos, para probar sin hardware (D-06, CP-01).

### Requisitos EARS
**A · Núcleo**
- **R1.** El núcleo debe ser una sola aplicación Spring Boot sin estado en el paquete `pe.edu.pucp.tesis.spazia` con los 16 módulos de 06 §3; cada módulo debe declarar `@ApplicationModule(allowedDependencies = …)` igual a modules.md §3 (D-02, DLT-026).
- **R2.** Cuando se ejecuta `mvn verify`, el sistema debe correr `ApplicationModules.of(SpaziaApplication.class).verify()` y fallar ante cualquier dependencia no permitida, ciclo o acceso a un paquete `internal` ajeno (CP-03, RNF-22).
- **R3.** Cuando llega `GET /api/v1/health`, el núcleo debe responder 200, `Cache-Control: no-store` y `{"status":"ok"}` sin sesión (operación `getHealth`, `security: [{}]`).
- **R4.** Cuando la ruta bajo `/api/` no existe en el contrato, el núcleo debe responder 404 `application/problem+json` con el título del componente `NotFound`.
- **R5.** Cuando una petición que cambia estado (POST, PUT, PATCH, DELETE) llega sin *token* anti-CSRF o con `Origin` distinto del dominio configurado, el núcleo debe responder 403 `Problem` antes de despachar (SPEC-003 R9).
- **R6.** Cuando una petición trae un parámetro de consulta que la operación no declara, el núcleo debe responder 400 `Problem` con `errors[{field, message}]` (rechazo de campos desconocidos, SPEC-003 §2.6).
- **R7.** Cuando una operación del contrato que exige sesión llega sin ella, el núcleo debe responder 401 `Problem`; ninguna ruta salvo `/auth/login`, `/auth/callback` y `/api/v1/health` debe ser anónima (INV-05).
- **R8.** Todo error debe salir como `Problem` (RFC 9457) válido contra el esquema del OpenAPI, con `correlation_id`, título en español del componente y sin trazas ni nombres de clases.
- **R9.** Toda respuesta del núcleo debe llevar las cabeceras de SPEC-003 §2.6 que corresponden al núcleo.

**B · Web**
- **R10.** La web debe construirse con React 19, Vite, Tailwind 4 y shadcn/ui sobre `tokens.css` de SPEC-004 §2.2 a §2.8 (tres capas, atributos `data-*` en `<html>`, `spazia.prefs.v1`, preajustes «Spazia» y «Clásico») (D-15, DLT-021).
- **R11.** Todo texto visible debe salir de un catálogo único en español listo para traducción; un control determinista debe fallar ante cualquier literal visible fuera del catálogo (FE-96, DLT-019: 0 literales fuera del catálogo).
- **R12.** La web debe ofrecer las rutas del mapa de navegación de SD-01 (SPEC-004 §2.9); una ruta no construida debe ocultarse del menú y, abierta por URL, mostrar un estado vacío; una ruta no permitida al rol debe mostrar «Esta sección no está disponible para tu rol».
- **R13.** Cuando corre la CI de la web, un paso debe medir en gzip el grafo inicial de `/panel` y fallar si JS > 120 kB, CSS > 20 kB, fuente > 51 kB (DLT-051) o JS + CSS > 140 kB (SPEC-004 §2.11, RNF-17, X-24, X-26; valores ESTIMADO).
- **R14.** Cuando corre el humo de la web, Playwright con axe debe dar en cada ruta construida 0 violaciones serias o críticas, 0 errores de consola, 0 términos prohibidos y 0 desplazamiento horizontal a 390 px (RNF-18, 06 §8).

**C · Nodo y emulador**
- **R15.** El agente `spazia_node` debe ser Python `asyncio` con una capa de abstracción de 5 interfaces (sensor ambiental, pantalla, zumbador, fuente de conteo, reloj), cada una con controlador real y simulado elegido por un archivo local (D-06).
- **R16.** Cuando el agente produce un mensaje, debe guardarlo primero en una cola SQLite local (WAL, un único escritor, `synchronous=NORMAL`) y solo borrarlo tras el acuse del publicador; debe purgar lo confirmado y lo de más de 7 días y emitir `queue_high` al superar el umbral (D-06).
- **R17.** Todo mensaje debe llevar el sobre v1 (`v`, `msg_id` UUIDv7, `sent_at`, `config_version`, `reason`, `traceparent` opcional) sin `space_id`, `node_id`, `kind` ni `received_at` en el cuerpo (INV-06), con nulos y `n=0` cuando no hay muestras (INV-03).
- **R18.** Cuando se ejecuta el emulador, debe correr el mismo agente con controladores simulados para N nodos y producir mensajes que validan contra `contracts/schemas` (CP-01, RF-03).

**D · Heredado de F0-01**
- **R19.** La CI debe correr CP-01 con `node --experimental-strip-types --test tools/acceptance/contracts/*.spec.ts`.
- **R20.** Toda instalación de dependencias de Python en la CI debe usar `--require-hashes` con archivos de requisitos con *hash*.
- **R21.** Ningún archivo de `contracts/harness/` debe superar 300 líneas (CONVENCIONES).
- **R22.** Los comandos de §2.6 deben funcionar tal como se listan, con el JDK 21 por `JAVA_HOME`.

### Criterios de aceptación
| # | Dado | Cuando | Entonces | Cubre |
|---|---|---|---|---|
| C1 | el núcleo construido | `mvn verify` | `ApplicationModules.verify()` pasa; con una clase de `booking` que importa `identity.internal`, falla | R1, R2 |
| C2 | el núcleo en marcha | `GET /api/v1/health` | 200, `no-store`, cuerpo válido contra el esquema de `getHealth` | R3, R9 |
| C3 | el núcleo en marcha | `GET /api/v1/no-existe` | 404 `application/problem+json` válido contra `Problem` | R4, R8 |
| C4 | el núcleo en marcha | `POST /api/v1/health` sin `Origin` ni *token* | 403 `Problem` | R5, R8 |
| C5 | el núcleo en marcha | `GET /api/v1/health?x=1` | 400 `Problem` con `errors[0].field = "x"` | R6, R8 |
| C6 | el núcleo en marcha | `GET /api/v1/me` sin sesión | 401 `Problem`; el recorrido de las 111 operaciones da anónimas solo las 3 permitidas | R7 |
| C7 | la web | el control de literales sobre un componente con `<p>Hola</p>` o `aria-label="Cerrar"` | falla con archivo y línea; sobre `t('…')`, pasa | R11 |
| C8 | el script de presupuesto | grafo de 141 kB | falla; con 139 kB pasa; con un recurso sobre su tope, falla | R13 |
| C9 | la web servida | humo Playwright+axe a 390 px | 0 serias o críticas, 0 errores de consola, 0 desplazamiento horizontal, menú según rol | R12, R14 |
| C10 | el agente con publicador caído | 10 mensajes producidos | los 10 quedan en la cola; al volver el publicador se envían en orden y se borran tras el acuse | R16 |
| C11 | el emulador con 3 nodos y 5 minutos de reloj acelerado | termina | todos los mensajes validan contra su esquema; ninguno lleva campos prohibidos; los minutos sin muestras traen nulos y `n=0` | R17, R18 |
| C12 | la CI | se ejecutan los flujos | CP-01 corre por glob; `pip` usa `--require-hashes`; `verify.py quick` sin avisos de tamaño en `contracts/harness/` | R19 a R21 |

### Fuera de alcance
Migraciones de SPEC-001 y conexión a la base (entran con su módulo en F1); ingreso OIDC, sesión y TOTP (SPEC-003 tareas 5 y 6); límites de tasa (SPEC-003 tarea 4); enlace MQTT real con `awsiotsdk` y aprovisionamiento (F1); interfaz web del emulador para flotas de 1 a 50 nodos (SD-05, F1) y flotas de 100 a 200 (DLT-012, `tools/loadgen`); imagen de contenedor y despliegue (F1); CSP con *hash* del guion previo al pintado (la fija `dev-infra`).

## 2. Diseño

### 2.1 Contratos
- Se implementan sin cambios `contracts/openapi/spazia-api.openapi.yaml` (`getHealth`, componentes `BadRequest`, `Unauthorized`, `Forbidden`, `NotFound`, esquema `Problem`) y `contracts/schemas/*.v1` del nodo. Ningún esquema se copia: las pruebas los leen desde `contracts/` por ruta relativa al repositorio.
- Decisión: el 400 del esqueleto se produce con un parámetro de consulta no declarado (R6). Motivo: es la única entrada inválida posible en la única operación implementada y aplica una regla ya fijada (SPEC-003 §2.6); evita controladores de prueba en producción.
- Decisión: métodos no declarados en una ruta existente responden 404 `Problem` [SUPUESTO]. Motivo: el contrato no declara 405 y la operación no existe; se revisa si el `qa` lo objeta.

### 2.2 Módulos (A)
- Árbol: `backend/pom.xml` (Spring Boot 4.1.2, Spring Modulith 2.1.1, Java 21, Maven 3.9.16 con *wrapper* `mvnw`), `backend/src/main/java/pe/edu/pucp/tesis/spazia/SpaziaApplication.java` y, por módulo, `package-info.java` con `@ApplicationModule` y un paquete `internal/` (los README existentes se conservan).
- `shared` aloja la cadena web: `shared/web/` (API pública de `shared`) con `ProblemFactory`, el manejador global `@RestControllerAdvice` y los filtros; `shared/internal/` su implementación. Decisión: el controlador de `getHealth` vive en `shared` [SUPUESTO]. Motivo: no depende de ningún módulo y modules.md no lo asigna; evita que `shared` dependa de otro módulo.
- Orden de la cadena de filtros (Decisión, motivo: lo barato y sin estado primero, y nada despacha sin pasar la defensa): (1) cabeceras de seguridad y `Cache-Control` de SPEC-003 §2.6; (2) `correlation_id`; (3) cabecera secreta de origen de la CDN (R16 de SPEC-003; activable por propiedad, apagada en `local` y `test`); (4) `Origin` y anti-CSRF en métodos que cambian estado (R5); (5) autenticación: sin sesión, toda ruta no anónima responde 401 (R7); (6) validación de parámetros (R6); (7) despacho; ruta sin manejador → 404 (R4). La ruta que no coincide con ninguna operación del contrato no pasa por el 401 del paso (5) y termina en 404, con o sin sesión. Decisión: el contrato OpenAPI es público, así que ese 404 no filtra nada, y R4 es más específica que R7, que rige solo sobre rutas del contrato.
- Aclaraciones del paso 3 (decisiones del orquestador): «kB» = 1000 bytes, como la medición de Vite y de X-26; el grafo inicial de `/panel` cuenta solo los *chunks* importados de forma estática, no los diferidos (SPEC-004 §2.11); el total JS + CSS de 140 kB es la suma de los topes de JS y CSS y se conserva como control del conjunto; en los métodos que cambian estado, sin sesión y sin *token* anti-CSRF el núcleo puede responder 403 `Problem` (el CSRF va antes de la sesión), y en GET responde 401.
- Spring Security se usa solo para la cadena y las cabeceras; la sesión real llega con SPEC-003 tarea 5. En el esqueleto, el nombre del *token* anti-CSRF es [SUPUESTO] `X-CSRF-Token` hasta esa tarea.
- `correlation_id`: el *trace-id* del `traceparent` entrante si es válido; si no, uno nuevo de 32 hexadecimales; va también en el registro.
- Compatibilidad Boot 4.1.2 con Modulith 2.1.1 [NO VERIFICADO]: si el *build* falla por ella, la tarea se detiene y el arquitecto abre una ADR para 2.2.0 (versions.md §notas). No se sube la versión sin ADR.

### 2.3 Web (B)
- Árbol: `frontend/` con `package.json` (`"type": "module"`), `vite.config.ts` (`build.manifest: true`, plugin de Tailwind 4), `src/main.tsx`, `src/app/` (cáscara, enrutador, guarda de rol), `src/theme/` (`tokens.css`, guion previo al pintado, almacén de preferencias, preajustes: tareas T1 a T4 de SPEC-004), `src/components/ui/` (shadcn), `src/i18n/` (catálogo), `src/routes/`, `scripts/` (presupuesto), `e2e/` (Playwright), `eslint-rules/`.
- Catálogo (FE-96): `src/i18n/es.ts` exporta un objeto `as const` con claves en inglés y valores en español; `src/i18n/index.ts` expone `t(key, params?)` con clave tipada. Ningún texto visible en componentes. El archivo cae en `tools/policy/ui-paths.txt` (`frontend/src/i18n/**`), así `check_terms.py --ui` le aplica `ui-terms.txt`.
- Control determinista (Decisión, motivo: corre en `npm run lint`, da archivo y línea y no depende del compilador de TypeScript 7): regla ESLint local `eslint-rules/no-ui-literals.js` que falla ante texto JSX no vacío y ante cadenas literales en `aria-label`, `title`, `placeholder`, `alt` y `label` fuera de `src/i18n/`; se prueba con `RuleTester` en Vitest (C7).
- Enrutador: React Router [SUPUESTO: versión estable vigente; no figura en versions.md, la tarea la fija en el *lockfile* y el orquestador la añade a versions.md]. Rutas de SPEC-004 §2.9 con carga diferida por ruta; `/panel` es la ruta inicial medida.
- Rol en el esqueleto: la cáscara lee `GET /api/v1/me` (`getMe`); sin sesión redirige a `/login`. En el humo, Playwright intercepta `getMe` con una respuesta válida del contrato por rol (sin tocar el núcleo).
- Presupuesto (R13): `scripts/budget.mjs` lee `dist/.vite/manifest.json`, toma la entrada `index.html` más los *chunks* estáticos e importados de `/panel`, comprime cada archivo con `node:zlib` gzip nivel 9 [SUPUESTO] y compara con los topes; la lógica de comparación vive en una función pura probada con 141, 139 y un recurso sobre su tope (C8).
- Node: se mantiene Node 22 en la CI (cumple «22 LTS o superior», 02 §13). Pregunta abierta: pasar a 24 LTS exige ADR (versions.md).

### 2.4 Nodo y emulador (C)
- Árbol: `edge/pyproject.toml` (Python ≥ 3.12, `ruff`, `pytest`, `jsonschema`), `edge/requirements-dev.txt` con *hash*, `edge/spazia_node/` con `envelope.py` (sobre, UUIDv7 propio según RFC 9562 porque 3.12 no trae `uuid7`), `queue.py` (SQLite WAL), `hal/` (5 interfaces y controladores simulados), `aggregator.py` (agregado por minuto con nulos y `n=0`), `publisher.py` (interfaz `Publisher`; en F0, `FilePublisher` que escribe JSONL y acusa), `config.py` (archivo local de selección de controladores), `agent.py` (bucle `asyncio`), `emulator.py`; `edge/tests/`.
- Emulador: `python -m spazia_node.emulator --nodes N --minutes M --seed S --out DIR` con reloj simulado acelerado; escribe `DIR/<node_id>.jsonl`, una línea `{"topic": …, "payload": {…}}` por mensaje, con el tópico `$aws/rules/tesis_spazia_<env>_ingest/v1/{node_id}/{kind}` (el `node_id` y el `kind` solo en el tópico, INV-06). Tipos mínimos: `readings`, `occupancy`, `heartbeat`, `event` (`queue_high`).
- La forma y los nombres de cada campo salen de `contracts/schemas/`; las pruebas validan con `jsonschema` (C11).

### 2.5 CI y herramientas (D)
- `contracts.yml`: nuevo paso con Node 22 que corre R19; instalación de Python con `pip install --require-hashes -r contracts/harness/requirements.txt`.
- `edge.yml`: `pip install --require-hashes -r edge/requirements-dev.txt` y luego `pip install --no-deps -e edge` (un editable no admite *hash*).
- Los archivos con *hash* se generan con `pip-compile --generate-hashes` o `uv pip compile --generate-hashes` [SUPUESTO: la herramienta disponible]; la primera línea comenta el comando.
- `api_checks.py` se divide en `api_checks.py` (OpenAPI: anónimas, públicas, nulos, sensibles, *webhooks*) y `api_extra_checks.py` (herramientas, SSE, AsyncAPI, compatibilidad), cada uno ≤ 300 líneas, sin cambiar su comportamiento: `run.py` da la misma salida antes y después.
- `frontend.yml`: `npm ci`, `lint`, `test`, `build`, `budget`, instalación de Chromium de Playwright y `e2e`.

### 2.6 Comandos (para la memoria del proyecto y la configuración de arranque)
| Pieza | Comando | Dónde |
|---|---|---|
| núcleo · *build* y pruebas | `JAVA_HOME=<JDK 21> ./mvnw -B -ntp verify` | `backend/` |
| núcleo · arrancar | `JAVA_HOME=<JDK 21> ./mvnw spring-boot:run` (puerto 8080) | `backend/` |
| web · instalar | `npm ci` | `frontend/` |
| web · revisar | `npm run lint && npm test` | `frontend/` |
| web · *build* y presupuesto | `npm run build && npm run budget` | `frontend/` |
| web · humo | `npx playwright install chromium && npm run e2e` | `frontend/` |
| web · desarrollo | `npm run dev` (Vite, puerto 5173, *proxy* `/api` → 8080) | `frontend/` |
| nodo · instalar | `python -m pip install --require-hashes -r requirements-dev.txt && python -m pip install --no-deps -e .` | `edge/` |
| nodo · revisar | `python -m ruff check . && python -m ruff format --check . && python -m pytest -q` | `edge/` |
| emulador | `python -m spazia_node.emulator --nodes 3 --minutes 5 --out out/` | `edge/` |
| CP-01 | `node --experimental-strip-types --test tools/acceptance/contracts/*.spec.ts` | raíz |

`launch.json`: «web» (`npm run dev` en `frontend/`) y «núcleo» (`./mvnw spring-boot:run` en `backend/` con `JAVA_HOME`). `tools/verify/modules.py` ya usa `mvn`, los *scripts* `lint`/`test` y `ruff`/`pytest`; si se adopta `./mvnw`, el orquestador lo ajusta allí.

### 2.7 Datos, eventos, seguridad y observabilidad
- Datos: ninguna tabla del núcleo en este lote; la cola del nodo es local (`queue.sqlite`, una tabla `outbox(id, topic, payload, created_at, acked)`), no compartida.
- Eventos: ninguno entre módulos todavía; `queue_high` es un evento del nodo (`event.v1`).
- Seguridad: R5, R7 y R9; sin CORS con credenciales; ningún secreto en el código ni en la configuración versionada; la cabecera de origen se lee de una variable de entorno.
- Observabilidad: registro JSON del núcleo con `correlation_id`; el agente registra al diario de systemd en formato JSON (en F0, a la salida estándar).

## 3. Tareas
| N.º | Tarea | Cubre | Prueba clave |
|---|---|---|---|
| T1 | Esqueleto Maven, 16 módulos con `allowedDependencies`, prueba de módulos | R1, R2 | CP-03 |
| T2 | Cadena de filtros, `ProblemFactory`, manejador global, `getHealth` | R3 a R9 | CP-02 esqueleto; prueba de contrato contra `Problem` |
| T3 | Vite + React + Tailwind + shadcn, `tokens.css`, preferencias y preajustes (SPEC-004 T1 a T4) | R10 | prueba unitaria de preferencias; axe |
| T4 | Catálogo, `t()` y regla `no-ui-literals` con sus pruebas | R11 | FE-96 |
| T5 | Cáscara, enrutador, guarda de rol, estados vacío y no autorizado (SPEC-004 T5) | R12 | humo por rol |
| T6 | Script de presupuesto y su paso de CI (SPEC-004 T7) | R13 | presupuesto de paquete |
| T7 | Humo Playwright+axe a 390 px y control de contraste (SPEC-004 T6) | R14 | humo de la web |
| T8 | `pyproject`, sobre, UUIDv7, cola SQLite, purga y `queue_high` | R15 a R17 | C10 |
| T9 | Controladores simulados, agregador, publicador de archivo y emulador | R17, R18 | C11 |
| T10 | CP-01 por glob, `--require-hashes`, división de `api_checks.py` | R19 a R21 | C12 |

## 4. Verificación

### Plan de QA por invariante
| Invariante | Requisitos | Prueba | Criterio |
|---|---|---|---|
| INV-03 | R17 | `edge/tests`: minuto sin muestras → nulos y `n=0`, nunca cero inventado; CP-01 | 0 ceros en minutos sin muestra |
| INV-05 | R7 | prueba del núcleo que recorre las 111 operaciones del OpenAPI y exige 401 sin sesión salvo las 3 anónimas | 0 rutas de datos anónimas |
| INV-06 | R17, R18 | `edge/tests`: ningún cuerpo trae `space_id`, `node_id`, `kind`, `received_at`; CP-01 | 0 campos prohibidos |
| D-02 / RNF-22 | R1, R2 | CP-03 con una violación provocada en una rama de prueba | falla ante la violación |

### Comandos y resultado esperado
Los de §2.6, todos con código 0; además `python -X utf8 tools/verify/verify.py quick` y `python -X utf8 scripts/ci/validate_contracts.py`.

### Evidencia prevista
- EV: tamaños gzip de `/panel` (MEDIDO por `npm run budget`); resultado de CP-03 y del humo axe; versión efectiva de Boot y Modulith que compila.
- FIG: captura de `/panel` en «Spazia» y «Clásico» a 390 px (SPEC-004 T8).

## 5. Antecedente en el prototipo
Se consultaron `referencia_visual.md` y `defectos_regresion.md` (skill `consulta-mvp`). Se toma la estética base (DLT-021) y la lección del paquete de 142,66 kB reducido a 113,96 kB gzip (X-26, MEDIDO) y del LCP móvil de 4,84 a 6,29 s (X-24, MEDIDO): de ahí el presupuesto como paso de la CI y no como revisión manual. Se mejora con textos en catálogo, fronteras de módulos comprobadas y cola local del nodo. No se copia código.

## 6. Riesgos
- [NO VERIFICADO] Boot 4.1.2 con Modulith 2.1.1; TypeScript 7 y Vite 8 con ESLint (versions.md). Si falla, ADR antes de cambiar versiones.
- [SUPUESTO] Topes del presupuesto (ESTIMADO, SPEC-004 §2.11) hasta medirlos; no se relajan sin delta propuesto.
- [SUPUESTO] 405 → 404, `GetHealth` en `shared`, nombre del *token* anti-CSRF, gzip nivel 9, React Router.
- DLT-026 sigue propuesto; si se rechaza, cambia `allowedDependencies` y con ello CP-03.
- Pregunta abierta: ¿Node 24 LTS en la CI (ADR) o se mantiene 22 hasta F1?
