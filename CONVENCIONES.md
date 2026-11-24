# Convenciones

Fuente única de las convenciones del repositorio. Cada regla indica cómo se verifica. Una violación de lo
verificable bloquea el *commit*, el *push* o la integración continua.

## Estructura del repositorio

```text
Spazia/
├── README.md · CONVENCIONES.md · .gitignore · .gitattributes · .editorconfig
├── contracts/   openapi/ · asyncapi/ · schemas/ · examples/
├── backend/     núcleo Java 21 + Spring Boot + Spring Modulith
├── frontend/    React 19 + Vite + Tailwind 4 + shadcn/ui
├── edge/        agente del nodo (spazia_node), controladores simulados, emulador con interfaz web
├── functions/   sonda de disponibilidad (y funciones solo si se activa su condición)
├── tools/       verify/ · policy/ · loadgen/ (Go) · k6/ · assistant-eval/ · acceptance/
├── infra/       tofu/{bootstrap,persistent,environment} · cloud-init/ · node-provision/ · local/
├── docs/        architecture/ · adr/ · specs/ · guide/ · runbooks/ · evidence/
├── scripts/     safe-push.sh · safe-push.ps1 · smoke
├── .github/     workflows/ · pull_request_template.md · dependabot.yml
└── .githooks/   commit-msg · pre-commit · pre-push
```

`tools/acceptance/` guarda los escenarios de aceptación protegidos (ver su `LEEME.md`).

## Módulos del núcleo

Paquete raíz `pe.edu.pucp.tesis.spazia`; un subpaquete por módulo, con su `README.md`.

| Módulo | Responsabilidad |
|---|---|
| `space` | Espacios, zonas, geografía y fotos |
| `devices` | Nodos, configuración, órdenes, eventos, telemetría, modelos y despliegues |
| `telemetry` | Ingesta, lecturas y agregados |
| `occupancy` | Ocupación |
| `alerting` | Alertas y reglas |
| `recommendation` | Recomendaciones |
| `booking` | Reservas, eventos, cierres y mantenimientos |
| `notification` | Destinatarios, canales, avisos, boletín y encuestas |
| `reporting` | Indicadores, reportes y exportación |
| `scheduling` | Programación de tareas |
| `assistant` | Asistente conversacional |
| `operations` | Tareas de operadores e incidencias |
| `integration` | API pública y *webhooks* |
| `identity` | Usuarios, roles y autorización |
| `audit` | Auditoría y registros de la aplicación |
| `shared` | Tipos y utilidades comunes |

## Convenciones

| Tema | Regla | Verificación automática |
|---|---|---|
| Idioma | Identificadores, rutas, esquema, tópicos, claves y recursos en inglés; interfaz, documentación, comentarios y *commits* en español | Revisión de código; términos de interfaz (`tools/policy/ui-terms.txt`) |
| Nombres | Java `pe.edu.pucp.tesis.spazia.<módulo>`, `PascalCase` / `camelCase` / `UPPER_SNAKE`; SQL `snake_case` singular, `<tabla>_id`, `ix_`, `uq_`, `ck_`, `fk_`, `ex_`; TypeScript `PascalCase.tsx`, `useX.ts`, carpetas `kebab-case` por funcionalidad; Python `snake_case`, paquete `spazia_node`; nube `tesis-spazia-<entorno>-<recurso>` con etiqueta `project=tesis-spazia`; REST en plural `kebab-case` bajo `/api/v1` | Linters, `tofu validate`, revisión |
| Comentarios | En español; encabezado de 1 a 3 líneas en cada clase o módulo público con su responsabilidad y el requisito o decisión que implementa (`RF-##`, `D-##`, `INV-##`); los comentarios explican el porqué; sin código comentado; solo `TODO(SPEC-###)` | `tools/verify` (encabezado presente, sin pendientes huérfanos) |
| Modularidad | Un módulo por dominio con API pública mínima; sin ciclos; archivos de 300 líneas o menos y funciones de 40 o menos como guía | Spring Modulith, `eslint` con fronteras, `tools/verify` (aviso por tamaño) |
| Errores | RFC 9457 en la API; mensajes al usuario en español claro, sin detalles internos | Pruebas de contrato |
| Formato | Spotless con google-java-format; Prettier y ESLint; Ruff; sqlfluff; `gofmt`; `tofu fmt` | *Hook* tras cada edición, `scripts/safe-push.*` y CI |
| *Commits* | *Conventional Commits* en español, en imperativo, atómicos, ámbito igual al módulo; sin coautores, firmas ni enlaces de sesión | *Hook* `commit-msg` |
| Lugar | Ningún nombre ni abreviatura del lugar piloto en identificadores, recursos ni datos versionados | Lista local de términos (`pre-commit`, `scripts/safe-push.*`) |
| Pruebas | No se borran ni se desactivan pruebas para que pasen; no se codifican valores para los casos de prueba | `tools/verify` (`pre-commit`, `scripts/safe-push.*`, CI) |
| Secretos | Nunca en el repositorio; los valores llegan por entorno o por el almacén de parámetros | Patrones en `pre-commit`, `scripts/safe-push.*` y CI |

## Idioma por capa

| Capa | Idioma |
|---|---|
| Interfaz de usuario, mensajes visibles, documentación, comentarios, mensajes de *commit* | Español |
| Código, identificadores, rutas, esquema de base de datos, tópicos, claves de configuración, nombres de recursos de nube | Inglés |

La interfaz no muestra identificadores, campos, siglas internas, trazas ni rótulos de datos de prueba; el origen de
un nodo emulado solo se indica en la consola de dispositivos del administrador.

## Ramas y *commits*

- Rama principal: `main`. Solo cambia por pull request; no se hace *push* a `main`.
- Ramas de vida corta: `feat/<fase>-<tema>`, `fix/<tema>`, `docs/<tema>` o `chore/<tema>`, en minúsculas y con
  guiones. Los nombres de ramas son neutros: no incluyen nombres de herramientas.
- *Commit*: `tipo(ámbito): descripción` con `tipo` en `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`,
  `build`, `ci`, `chore` o `revert`; el ámbito es el módulo (`booking`, `devices`, `frontend`, `edge`, `infra`...).
  Línea de asunto de 100 caracteres o menos. Los documentos que afecta un cambio van en el mismo *commit*.
- Publicación únicamente con `scripts/safe-push.sh` o `scripts/safe-push.ps1`.
