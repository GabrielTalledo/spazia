# Web (esqueleto)

**Estado.** Esqueleto de SPEC-005 §2.3 (LOTE-F0-06): cáscara, enrutador, guarda por rol, catálogo de textos, preferencias y presupuesto de tamaño. Las vistas reales llegan por módulo desde F1. Código: `frontend/`.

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
- RNF-17: `scripts/budget.mjs` mide en gzip (nivel 9, kB = 1000 B) el grafo estático de `/panel` y falla si JS > 120 kB, CSS > 20 kB, fuente > 50 kB o JS + CSS > 140 kB. Medido en la CI: JS 111,20 kB + CSS 6,27 kB = 117,47 kB (MEDIDO; fila EV-### pendiente).
- RNF-18: humo de Playwright con axe por ruta construida (0 violaciones serias o críticas, 0 errores de consola, sin desplazamiento horizontal a 390 px).

## 4. Pruebas
`npm run lint && npm test` (Vitest: regla con `RuleTester`, preferencias, tokens, rutas), `npm run build && npm run budget`, `npm run e2e`. Escenarios protegidos: FE-96 6/6 y PV-11/RNF-17 6/6 (MEDIDO).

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
