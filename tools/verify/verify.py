"""Verificación del repositorio del producto (Python estándar, sin dependencias externas).

Uso (desde la raíz del repositorio):
  verify.py quick [--staged]                        estructura, rutas locales, pendientes, encabezados, tamaño, CI
  verify.py full [--staged | --range A..B] [--ci] [--strict]
                                                    quick + términos, secretos, interfaz, pruebas y módulos
  verify.py modules [--staged | --range A..B]       módulos con cambios
  verify.py lint [--staged | --range A..B] [--strict]   formato y lint de los módulos con proyecto
  verify.py test [--staged | --range A..B] [--strict]   pruebas dirigidas rápidas de esos módulos
  verify.py controls [--staged | --range A..B] [--message ARCHIVO]   controles contra el juego de pruebas
  verify.py check-message ARCHIVO                   formato del mensaje y decisión exigida por los controles
  verify.py range                                   rango de commits que se subiría (vacío si no hay commits)

Salida: 0 correcto, 1 hallazgos, 2 error de configuración. Los avisos no cambian la salida.
"""
from __future__ import annotations

import argparse
import ast
import pathlib
import re
import subprocess
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import gitio  # noqa: E402
import suite_controls  # noqa: E402
from modules import changed_modules, run_modules  # noqa: E402,F401
from messages import check_controls, check_message  # noqa: E402,F401
from report import MAX_DETAIL_LINES, Report, show  # noqa: E402,F401

ROOT = gitio.ROOT
POLICY = ROOT / "tools" / "policy"
MAX_FILE_LINES = 300

# Rutas del taller que no pueden entrar al producto; respaldo si falta `.git/info/exclude` (armadas por partes).
SHOP_FALLBACK = (".d" + "ev", ".cla" + "ude", "CLA" + "UDE.md", "CLA" + "UDE.local.md", ".mcp.json", "docs/dis" + "eno")

# Carpetas del árbol inicial del producto (06 §3): deben existir y tener contenido.
STRUCTURE = (
    "contracts/openapi", "contracts/asyncapi", "contracts/schemas", "contracts/examples",
    "backend", "frontend", "edge/spazia_node", "functions",
    "tools/verify", "tools/policy", "tools/loadgen", "tools/k6", "tools/assistant-eval", "tools/acceptance",
    "infra/tofu/bootstrap", "infra/tofu/persistent", "infra/tofu/environment",
    "infra/cloud-init", "infra/node-provision", "infra/local",
    "docs/runbooks", "docs/evidence", ".githooks", "scripts", ".github/workflows",
)

CODE_EXTENSIONS = {".java", ".kt", ".ts", ".tsx", ".js", ".jsx", ".py", ".go", ".tf", ".sh", ".ps1", ".sql"}
SKIPPED_PARTS = {"node_modules", "target", "dist", ".git", "__pycache__"}
# Pendientes sin identificador de especificación (el patrón se arma por partes para no coincidir consigo mismo).
PENDING = re.compile(r"\b(?:" + "TO" + "DO|FIX" + r"ME)\b(?!\s*\(?\s*SPEC-\d+)")
JAVA_TYPE = re.compile(r"^public\s+(?:(?:abstract|final|sealed|non-sealed|strictfp)\s+)*"
                       r"(?:class|interface|enum|record|@interface)\s+(\w+)")
ACCEPTANCE_NAME = re.compile(r"^tools/acceptance/[\w./-]*(?:SPEC|FE|RF|INV|PV|CP)-\d+[\w./-]*\.spec\.ts$")
ACTION_REF = re.compile(r"^\s*(?:-\s*)?uses:\s*([^\s@]+)(?:@(\S+))?")
# Las acciones de terceros se fijan por SHA completo de 40 caracteres (política de CI); la etiqueta va en comentario.
FIXED_VERSION = re.compile(r"^[0-9a-f]{40}$")
# --- archivos a revisar ---------------------------------------------------------------------------------------

def read_files(paths: list[str], staged: bool) -> list[tuple[str, str]]:
    """Archivos de código revisables (ruta, texto), del índice o del árbol de trabajo."""
    result = []
    for path in paths:
        pure = pathlib.PurePosixPath(path)
        if pure.suffix not in CODE_EXTENSIONS or SKIPPED_PARTS & set(pure.parts):
            continue
        data = gitio.read_index(path) if staged else gitio.read_worktree(path)
        if data is None or gitio.is_binary(data):
            continue
        result.append((path, data.decode("utf-8", "replace")))
    return result


def shop_matches(paths: list[str]) -> list[str]:
    patterns = gitio.exclusion_patterns() + [re.compile(re.escape(p) + r"(?:/.*)?\Z") for p in SHOP_FALLBACK]
    return [p for p in paths if any(x.match(p) for x in patterns)]


# --- comprobaciones de «quick» --------------------------------------------------------------------------------

def check_structure() -> Report:
    report = Report()
    for folder in STRUCTURE:
        path = ROOT / folder
        if not path.is_dir() or next((q for q in path.rglob("*") if q.is_file()), None) is None:
            report.error(f"falta la carpeta {folder} o está vacía")
    return report


def check_shop_paths(paths: list[str]) -> Report:
    report = Report()
    for path in shop_matches(paths):
        report.error(f"ruta del taller en el producto: {path}")
    return report


def _is_test_or_generated(path: str) -> bool:
    return suite_controls.is_test_file(path) or "components/ui/" in path or path.endswith(".d.ts")


def _missing_header(path: str, text: str) -> list[str]:
    """Clases o módulos públicos sin encabezado de comentario (Java, Python y TypeScript)."""
    pure = pathlib.PurePosixPath(path)
    lines = text.splitlines()
    if pure.suffix == ".java" and "/src/main/" in "/" + path and pure.name not in ("package-info.java", "module-info.java"):
        found = []
        for i, line in enumerate(lines):
            m = JAVA_TYPE.match(line)
            if not m:
                continue
            j = i - 1
            while j >= 0 and (not lines[j].strip() or lines[j].lstrip().startswith("@")):
                j -= 1
            if j < 0 or not lines[j].rstrip().endswith("*/"):
                found.append(f"{path}:{i + 1}: {m.group(1)} sin comentario de encabezado")
        return found
    if pure.suffix == ".py" and pure.name != "__init__.py" and not _is_test_or_generated(path) and text.strip():
        try:
            if ast.get_docstring(ast.parse(text)) is None:
                return [f"{path}: módulo sin cadena de documentación de encabezado"]
        except SyntaxError:
            return [f"{path}: no se puede analizar (sintaxis inválida)"]
    if pure.suffix in (".ts", ".tsx") and not _is_test_or_generated(path) and len(lines) > 5:
        first = next((ln.strip() for ln in lines if ln.strip()), "")
        if not first.startswith(("/**", "//", "/*")):
            return [f"{path}: módulo sin comentario de encabezado"]
    return []


def check_code(files: list[tuple[str, str]]) -> Report:
    report = Report()
    for path, text in files:
        for i, line in enumerate(text.splitlines(), 1):
            if PENDING.search(line):
                report.error(f"{path}:{i}: pendiente sin identificador de especificación (usa SPEC-###)")
        for problem in _missing_header(path, text):
            report.error(problem)
        count = text.count("\n") + 1
        if count > MAX_FILE_LINES:
            report.warn(f"{path}: {count} líneas (guía: {MAX_FILE_LINES} o menos)")
    return report


def check_acceptance_names(paths: list[str]) -> Report:
    report = Report()
    for path in paths:
        name = pathlib.PurePosixPath(path).name
        if path.startswith("tools/acceptance/") and name not in ("LEEME.md", "README.md") \
                and not ACCEPTANCE_NAME.match(path):
            report.error(f"{path}: el escenario protegido debe llamarse *.spec.ts e incluir el ID del requisito")
    return report


def check_workflows(paths: list[str], staged: bool) -> Report:
    report = Report()
    for path in paths:
        if not re.match(r"\.github/(?:workflows|actions)/.+\.ya?ml\Z", path):
            continue
        data = gitio.read_index(path) if staged else gitio.read_worktree(path)
        for i, line in enumerate((data or b"").decode("utf-8", "replace").splitlines(), 1):
            m = ACTION_REF.match(line)
            if m and not m.group(1).startswith("./") and not (m.group(2) and FIXED_VERSION.match(m.group(2))):
                report.error(f"{path}:{i}: acción sin SHA fijo de 40 caracteres ({m.group(1)})")
    return report


def quick(staged: bool) -> Report:
    paths = gitio.staged_paths() if staged else gitio.tree_paths()
    report = check_structure()
    report.extend(check_shop_paths(paths))
    report.extend(check_code(read_files(paths, staged)))
    report.extend(check_acceptance_names(paths))
    report.extend(check_workflows(paths, staged))
    return report


# --- controles de pruebas y mensajes --------------------------------------------------------------------------

def default_range() -> str:
    """Rango que subiría el próximo push: contra la rama remota, contra main o todo el historial."""
    upstream = gitio.out("rev-parse", "--abbrev-ref", "--symbolic-full-name", "@{upstream}")
    if upstream:
        return f"{upstream}..HEAD"
    for base in ("origin/main", "main"):
        if gitio.ref_exists(base) and gitio.out("rev-parse", base) != gitio.out("rev-parse", "HEAD"):
            return f"{base}..HEAD"
    return "HEAD" if gitio.has_commits() else ""


# --- módulos, lint y pruebas ----------------------------------------------------------------------------------

def run_policy(extra: list[str]) -> Report:
    report = Report()
    result = subprocess.run([sys.executable, "-X", "utf8", str(POLICY / "check_terms.py"), *extra],
                            capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
    lines = (result.stdout + result.stderr).strip().splitlines()
    if result.returncode != 0:
        report.error(f"check_terms terminó con {result.returncode}")
        report.errors += [f"    {ln}" for ln in lines[-MAX_DETAIL_LINES:]]
    return report


def scope_paths(args: argparse.Namespace) -> list[str]:
    if args.staged:
        return gitio.staged_paths()
    if args.range:
        return gitio.range_paths(args.range)
    return gitio.tree_paths()


def full(args: argparse.Namespace) -> int:
    ok = True
    ok &= show("estructura, rutas, pendientes, encabezados y CI", quick(args.staged))
    scope = ["--staged"] if args.staged else []
    if args.ci:
        ok &= show("secretos", run_policy(["--list", str(POLICY / "secret-patterns.txt"), *scope]))
    else:
        ok &= show("términos vetados y secretos", run_policy(scope))
    ok &= show("términos de interfaz", run_policy(["--ui", *scope]))
    ok &= show("controles de pruebas", check_controls(None if args.staged or not args.range else args.range, None))
    paths = scope_paths(args)
    ok &= show("lint de los módulos con cambios", run_modules("lint", paths, args.strict))
    ok &= show("pruebas de los módulos con cambios", run_modules("test", paths, args.strict))
    print("verify full: " + ("correcto" if ok else "con fallos"))
    return 0 if ok else 1


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description="Verificación del repositorio del producto")
    ap.add_argument("command", choices=["quick", "full", "modules", "lint", "test", "controls", "check-message",
                                        "range"])
    ap.add_argument("file", nargs="?", help="mensaje de commit (solo check-message)")
    ap.add_argument("--staged", action="store_true", help="revisa lo preparado en el índice")
    ap.add_argument("--range", help="rango de commits A..B")
    ap.add_argument("--message", help="mensaje de commit contra el que se exigen las decisiones (controls)")
    ap.add_argument("--ci", action="store_true", help="sin la lista local de términos (la CI no la tiene)")
    ap.add_argument("--strict", action="store_true", help="una herramienta ausente de un módulo con proyecto falla")
    args = ap.parse_args(argv)
    if args.command == "range":
        print(default_range())
        return 0
    if args.command == "quick":
        return 0 if show("estructura, rutas, pendientes, encabezados y CI", quick(args.staged)) else 1
    if args.command == "full":
        return full(args)
    if args.command == "modules":
        print("\n".join(changed_modules(scope_paths(args))))
        return 0
    if args.command in ("lint", "test"):
        return 0 if show(args.command, run_modules(args.command, scope_paths(args), args.strict)) else 1
    if args.command == "controls":
        return 0 if show("controles de pruebas", check_controls(args.range, args.message)) else 1
    if not args.file:
        ap.error("check-message necesita el archivo del mensaje")
    return 0 if show("mensaje de commit", check_message(args.file)) else 1


if __name__ == "__main__":
    sys.exit(main())
