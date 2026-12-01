# Web

**Estado.** Esqueleto de SPEC-005 §2.3 (LOTE-F0-06): cáscara, enrutador, guarda por rol, catálogo de textos, preferencias y presupuesto de tamaño. LOTE-F0-07 añade la política de seguridad de contenido (CSP) con *hash* del guion previo al pintado. LOTE-F1-09 añade la caché de consultas y el flujo en vivo, y LOTE-F1-10 el panel del espacio y la consola de dispositivos. Código: `frontend/`.

## 1. Qué hace
Aplicación de una página con React 19, Vite, Tailwind 4 y componentes de shadcn/ui sobre `tokens.css` (SPEC-004). Hoy ofrece la cáscara (`Shell`, `Header`, `Sidebar`), la vista de ingreso y el panel vacío.

## 2. Cómo fluye
```mermaid
flowchart LR
  H["index.html + prepaint.js<br/>(data-* de preferencias)"] --> M[main.tsx]
  M --> R["router.tsx<br/>carga diferida por ruta"]
  R --> S["Shell: getMe"]
  S -->|sin sesión| L[/login/]
  S --> G["RouteGate: rol y ruta construida"]
  G --> V[Vista]
  T["i18n/es.ts: t(clave)"] --> V
```
- `routes.ts` es la lista única de rutas (SD-01): alimenta la barra lateral, el enrutador y la guarda. Una ruta no construida se oculta del menú y, abierta por URL, muestra un estado vacío; una ruta no permitida al rol muestra «Esta sección no está disponible para tu rol». El servidor decide siempre la autorización real (PV-07).
- `useSession` consulta `GET /api/v1/me` (`getMe`); sin sesión redirige a `/login`.
- Preferencias (`theme/prefs.ts`, `store.ts`): se guardan con la clave `spazia.prefs.v1`, con preajustes «Spazia» y «Clásico»; `prepaint.js` las aplica como atributos `data-*` de `<html>` antes de pintar, para evitar parpadeo.
- Tipos de la API: `src/api/schema.d.ts` se genera desde el OpenAPI de `contracts/` (`npm run gen:api`).

## 3. Invariantes y controles
- FE-96: todo texto visible sale de `src/i18n/es.ts` (claves en inglés, valores en español, `t(clave)` tipada). La regla ESLint `eslint-rules/no-ui-literals.js` falla ante texto JSX o literales en `aria-label`, `title`, `placeholder`, `alt` y `label` fuera del catálogo, con archivo y línea.
- RNF-17: `scripts/budget.mjs` mide en gzip (nivel 9, kB = 1000 B) el grafo estático de `/panel` y falla si JS > 135 kB, CSS > 20 kB, fuente > 51 kB o JS + CSS > 155 kB (DLT-040, propuesto; antes 120 y 140). Con el panel y la consola: JS ≈ 132,7 kB y JS + CSS ≈ 141 kB (MEDIDO en local; fila EV-### pendiente). El gráfico (uPlot) va en un fragmento aparte de ≈ 22 kB.
- RNF-18: humo de Playwright con axe por ruta construida (0 violaciones serias o críticas, 0 errores de consola, sin desplazamiento horizontal a 390 px).

## 3.1 CSP con *hash* del guion previo al pintado (SPEC-003 R35, §2.6)
El guion `prepaint.js` debe ejecutarse en línea, antes de cargar el paquete, para aplicar el tema sin parpadeo (SPEC-004). Una CSP estricta prohíbe los guiones en línea salvo que se autoricen por su *hash* SHA-256; `'unsafe-inline'` no se admite.

```mermaid
flowchart LR
  P["src/theme/prepaint.js"] --> V["vite.config.ts<br/>plugin spazia-prepaint"]
  V -->|"inserta &lt;script&gt; en index.html"| H[HTML final]
  F[("frontend/csp/<br/>content-security-policy.json")] --> V
  V -->|"hash del HTML final ≠ archivo"| X["la construcción falla"]
  F --> PV["vite preview<br/>cabecera CSP"]
  F --> CDN["infra/tofu/environment/headers.tf<br/>política de la CDN"]
  N["npm run csp:hash"] -->|"reescribe script-src"| F
```
- **Archivo único.** `frontend/csp/content-security-policy.json` guarda las directivas de §2.6 como lista ordenada; `script-src` = `'self'` y `'sha256-<base64>'`. Lo leen la construcción, la vista previa y la CDN, de modo que la web local y la nube no pueden divergir.
- **Falla por diferencia.** En `generateBundle` (orden `post`), el plugin calcula el *hash* del guion tal como queda en el HTML publicado (`csp/policy.mjs`, `checkHtml`) y detiene la construcción si no figura en el archivo. La CI no reescribe archivos versionados: quien cambia `prepaint.js` ejecuta `npm run csp:hash` y versiona el resultado.
- **Prueba bajo la política real.** `vite preview` sirve la misma cabecera, así que la prueba de extremo a extremo corre con la CSP de producción y exige 0 eventos `securitypolicyviolation`.
- **Sin recursos en línea.** `assetsInlineLimit: 0` evita fuentes o imágenes como `data:` que la política no admite para fuentes.
- Pregunta abierta: los orígenes de las teselas del mapa para `img-src` no están fijados (§2.6); no se agregan, ni con comodines, hasta que se decidan.

## 3.2 Caché, flujo en vivo, panel y consola (LOTE-F1-09 y F1-10)
- **Caché** (ADR-0008): `@tanstack/react-query`; `src/api/{http,endpoints,queries}.ts` envuelven los operationId con tipos generados, con `ETag`/304.
- **Flujo en vivo** (`src/live/`): `LiveClient` abre SSE con `Last-Event-ID`; ante `resync` invalida las consultas; si el flujo cae, sondea cada 30 s con `ETag`. `ConnectionStatus` lo muestra con texto.
- **Marco** (`src/app/`): `SpaceGate` y `SpaceSelect` fijan el espacio activo; títulos de página por ruta.
- **Panel** (`src/routes/panel/`): módulos de ocupación, condiciones, día, historial y acerca de; gráficos en `src/charts/` con tabla de datos equivalente, y frescura por dato (`lib/frescura.ts`). El UV se rotula «orientativo».
- **Consola de dispositivos** (`src/features/devices/`, SPEC-009): lista, tarjeta de estado, pestañas de configuración (comparación deseada/informada), telemetría, eventos y órdenes, y panel de cuarentena para el administrador. La configuración se valida en el cliente con `validation.ts` contra `contracts/schemas/node-config.v2.schema.json` (sin `ajv`: la CSP no admite `eval`). Textos en `src/i18n/devices.ts`.
- Archivos importados del MVP (DLT-021, DLT-029): `.dev/policy/frontend_importados.csv`.
- Pruebas: `e2e/panel.spec.ts` y `e2e/devices.spec.ts` (con axe), `src/live/stream.test.ts`.

## 4. Pruebas
`npm run lint && npm test` (Vitest: regla con `RuleTester`, preferencias, tokens, rutas, deriva del *hash* de la CSP), `npm run build && npm run budget`, `npm run e2e`. Escenarios protegidos en la CI del PR #4: FE-96 6/6 y PV-11/RNF-17 6/6 (MEDIDO, EV-006); PV-07 CSP con *hash* 4/4 (MEDIDO, EV-007; solo la política en código, la CDN de `prod` es de F1).

## 5. Decisiones
- ADR-0003 (estado «propuesta», la aprueba el tesista): TypeScript 7.0.2 compila y revisa tipos, pero no ofrece API de JavaScript. Por eso la regla de ESLint usa un analizador propio (`eslint-rules/oxc-parser.js`) y los tipos de la API se generan con `npx` fijando TypeScript 5.9.3 y `openapi-typescript` 7.13.0.
- React Router 8.5.3 como enrutador [SUPUESTO de SPEC-005; fijado en el *lockfile*].
- Node 22 en la CI hasta que una ADR decida 24.

## Preguntas de defensa
1. **¿Cómo se garantiza que no haya texto fuera del catálogo?** La regla `no-ui-literals` corre en `lint` y falla con archivo y línea; tiene su propia prueba con casos válidos e inválidos (FE-96).
2. **¿Por qué una regla propia y un analizador aparte?** Con TypeScript 7 las herramientas que dependen de su API de JavaScript no resuelven; ADR-0003 propone conservar TS 7 y usar un analizador independiente en lugar de retroceder de versión.
3. **¿Qué impide que la web engorde?** `budget.mjs` en la CI mide el grafo inicial de `/panel` y falla sobre los topes; hoy 117,47 kB de 140 kB (MEDIDO).
4. **¿La guarda de rutas es seguridad?** No: solo decide qué se muestra. La autorización real la hace el servidor (PV-07) y devuelve 401 o 403.
5. **¿Cómo se evita el parpadeo de tema?** `prepaint.js` aplica las preferencias guardadas a `<html>` antes de pintar.
6. **¿Por qué la CSP admite un guion en línea si eso es riesgoso?** Solo admite ese guion exacto, por su *hash* SHA-256; cualquier otro guion en línea, incluido uno inyectado, se bloquea. No se usa `'unsafe-inline'`. Ver `frontend/csp/content-security-policy.json`.
7. **¿Qué pasa si alguien modifica `prepaint.js` y olvida la CSP?** La construcción falla con un mensaje que remite a `npm run csp:hash`; nunca se publica una web cuyo guion la CSP bloquearía. Ver el plugin `spazia-prepaint` en `frontend/vite.config.ts`.
8. **¿Cómo se asegura que la CDN aplique la misma política?** `environment/headers.tf` lee el mismo archivo con `jsondecode(file(...))`; el escenario PV-07 de cabeceras comprueba que coinciden (2/2, EV-007).

## CAMBIO-019 · Búsqueda global y vistas nuevas
**Búsqueda global (mejora 19).** `Ctrl+K` (`Cmd+K`) o «Búsqueda» en la cabecera; sin texto muestra secciones y espacios; flechas y Enter abren la vista, Escape cierra y devuelve el foco. Las fuentes respetan el rol: alertas activas (hasta 12 espacios) y nodos solo para operador y administrador; «Mis reservas» desde hoy; máximo 6 resultados por grupo. El atajo se ignora dentro de un campo editable. Sin resultados, «Preguntar al asistente» rellena el campo sin enviarlo; el texto viaja en el estado de navegación, no en la dirección (en el modo sin IA no hay campo que rellenar). Marcos: WCAG 2.2 (<https://www.w3.org/TR/WCAG22/>) y heurísticas de Nielsen (<https://www.nngroup.com/articles/ten-usability-heuristics/>). Sin indicador IND-## asignado. Configuración: ninguna. Código: [`GlobalSearch`](../../frontend/src/app/GlobalSearch.tsx) y [`features/search/`](../../frontend/src/features/search/model.ts).

```mermaid
flowchart LR
  K[Ctrl+K o Buscar] --> P[Paleta] --> F[Filtro por rol] --> V[Vista elegida]
  F -->|sin resultados| A[Asistente: campo relleno sin enviar]
```

**Vistas nuevas o ampliadas del cambio.**

| Vista | Qué agrega | Detalle |
|---|---|---|
| Alertas y reglas | Procedimiento de respuesta y prueba de la regla con 7 días | [`alerting.md`](modules/alerting.md) |
| Desempeño de alarmas | Tablero por espacio y periodo (operador y administrador) | [`reporting.md`](modules/reporting.md) |
| Espacios y ficha | Ajuste y presentación del pronóstico | [`space.md`](modules/space.md) |
| Ficha del espacio | «¿Conviene ir ahora?» | [`assistant.md`](modules/assistant.md) |
| API pública y webhooks | Dirección SensorThings y entregas con duración y reenvío | [`integration.md`](modules/integration.md) |

Pruebas de la búsqueda (MEDIDO, local, 2026-11-30): `e2e/search.spec.ts` 3 de 3 a 390 y 1366 px, con axe sin hallazgos graves; backend real, 1920 px, tema oscuro y lector de pantalla [NO VERIFICADO].

Pregunta de defensa: **¿Puede la búsqueda revelar datos que el rol no ve?** Solo consulta las rutas que ese rol ya usa y filtra las secciones por la lista de rutas; la autorización la sigue aplicando el núcleo. Ver [`useSearchData`](../../frontend/src/features/search/useSearchData.ts) y [`model.test.ts`](../../frontend/src/features/search/model.test.ts).
