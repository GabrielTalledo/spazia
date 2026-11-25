# Módulo `shared`

**Estado.** Implementado en el esqueleto (SPEC-005, LOTE-F0-06). Es el único módulo con código: aloja la cadena web, los errores y la salud.

## 1. Responsabilidad
Núcleo transversal: errores RFC 9457, correlación, cabeceras seguras, verificación de `Origin` y anti-CSRF, control de contrato y la operación `getHealth`. No depende de ningún módulo (`allowedDependencies = {}`) para que cualquiera pueda usarlo sin crear ciclos. No decide la autorización real: la sesión llega con SPEC-003 (tarea 5).

## 2. API
- Pública (`shared/web/`): `ProblemFactory` (arma y escribe un `Problem` con título en español del componente del contrato, `correlation_id` y sin trazas), `Problem` y `FieldIssue`.
- Interna (`shared/internal/`): `ChainFilters` (los filtros), `SecurityConfig` (los registra), `ContractRegistry` (qué operaciones declara el OpenAPI), `GlobalExceptionHandler`, `HealthController` y `SecurityProperties`.
- Única operación servida: `GET /api/v1/health` (`getHealth`) → 200, `Cache-Control: no-store`, `{"status":"ok"}`, sin sesión y sin datos de la plataforma.

## 3. Tablas
Sin tablas. El módulo no tiene estado.

## 4. Eventos
Ninguno. El `correlation_id` se propaga por el atributo de la petición, la cabecera `X-Correlation-Id` y el registro (MDC).

## 5. Cómo fluye: la cadena de filtros (SPEC-005 §2.2)
Orden fijo: lo barato y sin estado primero, y nada se despacha sin pasar la defensa.

```mermaid
flowchart LR
  P[Petición] --> F1["1 Cabeceras de seguridad<br/>y no-store en /api y /auth"]
  F1 --> F2["2 correlation_id<br/>(traceparent válido o nuevo)"]
  F2 --> F3["3 Secreto de origen CDN<br/>(apagado por propiedad)"]
  F3 --> F4["4 Origin y anti-CSRF<br/>(POST, PUT, PATCH, DELETE)"]
  F4 --> F5["5 Contrato: 401 sin sesión"]
  F5 --> F6["6 Parámetros no declarados: 400"]
  F6 --> F7["7 Despacho; sin manejador: 404"]
```

Decisión R4 sobre R7: una ruta bajo `/api/` que no coincide con ninguna operación del contrato no pasa por el 401 del paso 5 y termina en 404 `Problem`, con o sin sesión. Motivo: el contrato OpenAPI es público, así que ese 404 no filtra nada, y R4 es más específica que R7, que rige solo sobre rutas del contrato. Consecuencia: `/auth/login` y `/auth/callback` responden 404 hasta que existan (F1). En los métodos que cambian estado, sin sesión y sin *token* el CSRF va antes y responde 403; en GET responde 401. Un método no declarado en una ruta existente también responde 404 [SUPUESTO].

## 6. Invariantes que protege
- INV-05: ninguna ruta salvo `/auth/login`, `/auth/callback` y `/api/v1/health` es anónima; CP-02 recorre las operaciones del contrato (111, con el *webhook*) y comprueba que solo esas tres lo son.
- R8: todo error es un `Problem` válido contra el esquema, sin trazas ni nombres de clases.
- RNF-22: CP-03 verifica las fronteras de los 16 módulos en cada compilación.

## 7. Pruebas
- `SkeletonProblemTest` (3) y `ModuleBoundariesTest` (2): `./mvnw -B -ntp verify` en `backend/` con el JDK 21 → 5 pruebas, 0 fallas (MEDIDO en el lote; fila EV-### pendiente).
- Escenarios de aceptación protegidos: CP-02 (11 casos) y CP-03 (7 casos). CP-03 7/7 en el equipo del tesista (MEDIDO). CP-02 arranca el servidor por un puerto y en ese equipo Tomcat no puede abrir sockets de bucle local; corre y está en verde en la CI de Linux (tras e8511af y 1f17445), no en el equipo.

## 8. Decisiones
D-02, RNF-22, SPEC-005 §2.2 (orden de la cadena), SPEC-003 §2.6 (cabeceras y rechazo de parámetros), R16 de SPEC-003 (secreto de origen). El controlador de `getHealth` vive aquí [SUPUESTO] porque no depende de otro módulo.

## Preguntas de defensa
1. **¿Por qué el CSRF se evalúa antes que la sesión?** Es una comprobación sin estado y barata; rechaza antes de consultar nada. Por eso un POST anónimo sin *token* recibe 403 y un GET anónimo recibe 401.
2. **¿Por qué una ruta desconocida da 404 y no 401 si no hay sesión?** R4 es más específica que R7; el contrato es público, de modo que el 404 no revela nada. R7 rige solo para rutas del contrato.
3. **¿Cómo se prueba que nada es anónimo por descuido?** CP-02 recorre todas las operaciones del contrato sin sesión y exige que únicamente las tres permitidas respondan sin 401.
4. **¿Cómo se evitan ciclos entre módulos?** Cada módulo declara `allowedDependencies` (igual a `modules.md` §3) y `ApplicationModules.verify()` corre en cada `verify`; `shared` no depende de ninguno.
5. **¿Por qué un 400 por parámetro no declarado?** Es la única entrada inválida posible en la única operación del esqueleto y aplica una regla ya fijada (SPEC-003 §2.6), sin añadir controladores solo para probar.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/`.
