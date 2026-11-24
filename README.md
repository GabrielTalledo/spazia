# Spazia

Plataforma IoT de borde y nube para espacios recreativos al aire libre. Nodos de campo miden las condiciones
ambientales y la ocupación; un núcleo en la nube las recibe, las evalúa y las convierte en alertas,
recomendaciones, reservas y reportes que usan visitantes, operadores y administradores. Proyecto de tesis
(PUCP).

## Árbol del repositorio

```text
Spazia/
├── README.md · CONVENCIONES.md · .gitignore · .gitattributes · .editorconfig
├── contracts/   openapi/ · asyncapi/ · schemas/ · examples/
├── backend/     núcleo Java 21 + Spring Boot + Spring Modulith
├── frontend/    React 19 + Vite + Tailwind 4 + shadcn/ui
├── edge/        agente del nodo (spazia_node), controladores simulados, emulador con interfaz web
├── functions/   sonda de disponibilidad
├── tools/       verify/ · policy/ · loadgen/ (Go) · k6/ · assistant-eval/ · acceptance/
├── infra/       tofu/{bootstrap,persistent,environment} · cloud-init/ · node-provision/ · local/
├── docs/        architecture/ · adr/ · specs/ · guide/ · runbooks/ · evidence/
├── scripts/     safe-push.sh · safe-push.ps1 · smoke
├── .github/     workflows/ · pull_request_template.md · dependabot.yml
└── .githooks/   commit-msg · pre-commit · pre-push
```

Cada carpeta tiene un `README.md` con su propósito. Las reglas de nombres, idioma, comentarios, formato y
*commits* están en [`CONVENCIONES.md`](CONVENCIONES.md).

## Cómo empezar

Requisitos: Git, Python 3 (para `tools/`), JDK 21, Node.js 22 o superior y, según el trabajo, Go y OpenTofu.

```sh
git clone <url-del-repositorio> && cd <carpeta>
git config core.hooksPath .githooks        # activa los hooks del repositorio
python tools/verify/verify.py quick        # verificación rápida de convenciones
python tools/policy/check_terms.py --list tools/policy/secret-patterns.txt   # escaneo de secretos
scripts/smoke                              # comprobación de humo de los servicios
```

En Windows, los *hooks* y `scripts/safe-push.sh` se ejecutan con Git Bash; `scripts/safe-push.ps1` es el
equivalente para PowerShell. Si el comando `python` no existe, los guiones prueban `python3` y `py -3`.

## Flujo de trabajo

1. Rama de vida corta con prefijo `feat/`, `fix/`, `docs/` o `chore/` (por ejemplo `feat/f1-reservas`).
2. *Commits* atómicos en español con formato *Conventional Commits* (`feat(booking): impedir reservas solapadas`).
3. Publicación solo con `scripts/safe-push.sh` (o `.ps1`), que verifica el árbol, el formato, las pruebas, los
   secretos, los términos de interfaz y la integridad de las pruebas antes de ejecutar `git push`.
4. Pull request con la plantilla del repositorio; la integración continua repite lo esencial por rutas.
5. Fusión por *rebase* con la integración continua en verde. `main` solo cambia por pull request.

## Seguridad

Nunca se versionan secretos: `.env*`, `secrets/`, claves y certificados están en `.gitignore`, el *hook*
`pre-commit` los busca en lo preparado y la integración continua repite el escaneo.
