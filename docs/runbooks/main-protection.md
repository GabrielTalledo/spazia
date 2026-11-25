# Protección de `main` (SD-17)

Objetivo: `main` solo recibe cambios por *pull request* con las verificaciones en verde, sin aprobación obligatoria (un solo autor; GitHub no permite aprobar el PR propio) y sin *push* directo (06 §11).

**Cuándo.** Solo después del primer PR en verde, porque las verificaciones requeridas deben existir con su nombre real. Lo aplica el orquestador con el tesista; no forma parte del lote de herramientas.

## Pasos
1. Abrir un PR de prueba y esperar los trabajos: `verify`, `secrets`, `infra`, `backend`, `frontend`, `edge`, `contracts` y `tools` (los que corran por rutas aparecen solo cuando cambian sus carpetas).
2. Definir como requeridos los que corren siempre: `verify / verify` y `secrets / gitleaks`. Los demás se agregan al ampliar los comandos de cada módulo.
3. Aplicar la regla (el nombre del repositorio lo conoce el tesista):

```text
gh api -X PUT repos/<propietario>/<repositorio>/branches/main/protection --input regla.json
```

Contenido de `regla.json`:

```json
{
  "required_status_checks": {"strict": true, "contexts": ["verify", "gitleaks"]},
  "enforce_admins": true,
  "required_pull_request_reviews": { "required_approving_review_count": 0 },
  "restrictions": null,
  "required_linear_history": true,
  "allow_force_pushes": false,
  "allow_deletions": false
}
```

## Comprobación
`gh api repos/<propietario>/<repositorio>/branches/main/protection --jq '.required_status_checks.contexts'` devuelve las dos verificaciones, y un `git push` directo a `main` es rechazado.

## Cómo deshacer
`gh api -X DELETE repos/<propietario>/<repositorio>/branches/main/protection`.

**Nota.** Los nombres exactos de los contextos se confirman con el primer PR [NO VERIFICADO]. `required_linear_history` acompaña a la fusión con `gh pr merge --rebase`.
