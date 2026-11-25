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

### 5.1 Filtro de origen `X-Origin-Verify` (R16, INV-14)
La API solo debe alcanzarse a través de la CDN. La CDN agrega a cada petición hacia el origen la cabecera secreta `X-Origin-Verify`; el paso 3 de la cadena (`OriginSecretFilter` en `ChainFilters`) responde 403 `Problem` si el valor no coincide con el vigente ni con el anterior. Aceptar dos valores permite rotar el secreto sin cortar el servicio: primero se publica el nuevo en el núcleo, luego en la CDN, y al final se retira el anterior.
- **Comparación en tiempo constante** (`MessageDigest.isEqual`), para no filtrar el secreto por diferencias de tiempo.
- **Falla cerrada.** Si el filtro está activo y el secreto falta o está vacío, ningún valor coincide y toda petición recibe 403; un error de configuración nunca abre la API.
- **Sin ruta exenta.** Ni siquiera `/api/v1/health`: la sonda sintética (F1) consulta la entrada pública a través de la CDN, que pone la cabecera, y no conoce el secreto (03 D-13, SPEC-003 §2.10). Las comprobaciones locales del contenedor usan el puerto de gestión en 127.0.0.1.
- El encendido real en `prod` (grupo de seguridad limitado a la CDN y secreto activo) lo verifica PV-07 (h) en F1.

## 6. Invariantes que protege
- INV-05: ninguna ruta salvo `/auth/login`, `/auth/callback` y `/api/v1/health` es anónima; CP-02 recorre las operaciones del contrato (120 desde la versión 1.1.0 del contrato, con el *webhook*) y comprueba que solo esas tres lo son.
- R8: todo error es un `Problem` válido contra el esquema, sin trazas ni nombres de clases.
- RNF-22: CP-03 verifica las fronteras de los 16 módulos en cada compilación.
- INV-14: el origen solo atiende peticiones que traen la cabecera secreta de la CDN, sin rutas exentas (§5.1).

## 7. Pruebas
- `SkeletonProblemTest` (3) y `ModuleBoundariesTest` (2): `./mvnw -B -ntp verify` en `backend/` con el JDK 21 → 5 pruebas, 0 fallas (MEDIDO en el lote; fila EV-### pendiente).
- Filtro de origen (LOTE-F0-07): `OriginSecretEnabledTest` (sin cabecera 403; con el valor vigente o el anterior 200), `OriginSecretDisabledTest` (desactivado no exige cabecera) y `OriginSecretFailClosedTest` (activo sin secreto 403), en `backend/src/test/java/pe/edu/pucp/tesis/spazia/shared/`. `./mvnw -B -ntp verify` → 8 pruebas, 0 fallas (MEDIDO en el lote; sin fila EV).
- Escenarios de aceptación protegidos: CP-02 (11 casos) y CP-03 (7 casos). CP-03 7/7 en la CI del PR #4 (MEDIDO, EV-008). CP-02 arranca el servidor por un puerto y en ese equipo Tomcat no puede abrir sockets de bucle local; corre y está en verde en la CI de Linux (tras e8511af y 1f17445), no en el equipo.

## 8. Decisiones
D-02, RNF-22, SPEC-005 §2.2 (orden de la cadena), SPEC-003 §2.6 (cabeceras y rechazo de parámetros), R16 de SPEC-003 (secreto de origen). El controlador de `getHealth` vive aquí [SUPUESTO] porque no depende de otro módulo.

## Preguntas de defensa
1. **¿Por qué el CSRF se evalúa antes que la sesión?** Es una comprobación sin estado y barata; rechaza antes de consultar nada. Por eso un POST anónimo sin *token* recibe 403 y un GET anónimo recibe 401.
2. **¿Por qué una ruta desconocida da 404 y no 401 si no hay sesión?** R4 es más específica que R7; el contrato es público, de modo que el 404 no revela nada. R7 rige solo para rutas del contrato.
3. **¿Cómo se prueba que nada es anónimo por descuido?** CP-02 recorre todas las operaciones del contrato sin sesión y exige que únicamente las tres permitidas respondan sin 401.
4. **¿Cómo se evitan ciclos entre módulos?** Cada módulo declara `allowedDependencies` (igual a `modules.md` §3) y `ApplicationModules.verify()` corre en cada `verify`; `shared` no depende de ninguno.
5. **¿Por qué un 400 por parámetro no declarado?** Es la única entrada inválida posible en la única operación del esqueleto y aplica una regla ya fijada (SPEC-003 §2.6), sin añadir controladores solo para probar.
6. **¿Cómo se impide que alguien llame a la API saltándose la CDN?** El filtro de origen exige la cabecera secreta que solo pone la CDN y responde 403 sin ella; si falta el secreto en la configuración, falla cerrado. Ver `OriginSecretFilter` en `shared/internal/ChainFilters.java` y `OriginSecretFailClosedTest`.

Código: `backend/src/main/java/pe/edu/pucp/tesis/spazia/shared/`.
