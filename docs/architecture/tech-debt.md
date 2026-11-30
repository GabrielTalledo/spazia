# Deuda técnica

Registro según `politicas/evolucion.md`: qué, dónde, costo de dejarla y propuesta. Origen: compuerta F0 (2026-11-25). Se atienden los tres primeros por fase.

| # | Qué | Dónde | Costo de dejarla | Propuesta |
|---|---|---|---|---|
| 1 | El anti-CSRF acepta cualquier token no vacío (AUD-F0-10) | `backend/.../shared/internal/ChainFilters.java` (`TODO(SPEC-003)`) | Bajo en F0 (no hay sesión); alto en cuanto exista | F2: prueba de que un token distinto del de la sesión da 403 |
| 2 | `space.slug` sin regla de formato; sirve de ruta pública y QR frente a 02 §9 (AUD-F0-22) | `docs/architecture/data-model.md` (L117) | Podría exponer el nombre del lugar en la URL y el QR | Declarar `slug` opaco (ULID o aleatorio) antes de la migración inicial de F1. **Atendida** (LOTE-F1-02): `SlugGenerator`, 10 caracteres base32 |
| 3 | ~~Versión menor de Python del nodo sin fijar~~ Cerrada 2026-11-25 (LOTE-F1-07): 3.13 fijada en `versions.md` (Raspberry Pi OS Trixie); la CI de `edge` prueba 3.12 y 3.13 (AUD-F0-24) | `docs/architecture/versions.md`, `.github/workflows/edge.yml`, `edge/pyproject.toml` | Ninguno | Cerrada |
| 4 | El límite de IAM no niega `iam:DetachRolePolicy` ni `iam:DeleteRolePolicy` sobre los roles protegidos (AUD-F0-11) | `infra/tofu/bootstrap/policies/boundary.json.tftpl` | `-deploy` o `-ci` podrían quitar a `-ci-plan` sus políticas de denegación | Añadir la denegación y su prueba con el siguiente cambio de `bootstrap` |
| 5 | Diferencia de 0,08 kB sin explicar entre dos mediciones del paquete (AUD-F0-12, EV-004) | `.dev/EVIDENCIAS.md` | Cifra de la tesis con ruido | Repetir en la CI con el mismo *lockfile* y anotar la causa |
| 6 | `verify.py quick` avisa por el tamaño de `schema.d.ts`, archivo generado (AUD-F0-13) | `tools/verify/` | Ruido en la verificación | Excluir archivos generados del aviso |
| 7 | Índice `mvp_huellas.json` en formato antiguo y sin 6 archivos de `frontend/` (AUD-F0-14) | `.dev/policy/` | `no_copia.py` menos preciso | `no_copia.py indexar` antes del primer import de F1 |
| 8 | Detalles de interfaz: cabecera sin selector ni menú de cuenta, título de documento único, «Ir al contenido», ingreso, diferencia de «Clásico» (IUI-F0-07 a 11) | `frontend/src/` | Pulido; afecta la rúbrica de personalidad | F1 (marco) y F2 (identidad e ingreso) |
| 9 | El presupuesto de tokens por conversación (60 000, incluye caché) puede agotarse en unos dos turnos con herramientas (ESTIMADO); el peor caso con reintento, 0,0147 USD (CALCULADO), supera la reserva de 0,01 USD (se liquida el costo real) | `backend/.../assistant/`, SPEC-019 R11 | Conversaciones largas cortadas antes de lo esperado | Medir el consumo por turno con las llamadas registradas y decidir si la caché leída cuenta para el tope |
| 10 | La procedencia de cada cambio no registra agente ni modelo (compuerta F5, R-02) | taller (`procedencia.jsonl`) | Respuesta incompleta a la pregunta de gobierno 3 | `/mejorar-fabrica`: añadir ambos campos al registrar el *commit* |
| 11 | Bajos de las revisiones de F5: el aprovisionador no valida CN ni curva del CSR al rotar (S-01); la serie marca choques de fechas pasadas y consulta sin límite (R-05); editar un evento permite moverlo al pasado sin aviso (R-06) | `functions/`, `backend/.../` | Bajo | Corregir en F6 o en la mejora continua |
