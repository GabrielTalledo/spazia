"""Aplica listas de términos o patrones (`categoría|regex`) a archivos, a lo preparado, a mensajes y a rangos de commits.

Sirve para términos vetados, patrones de secretos y términos de interfaz; no depende de ningún nombre concreto.

Uso (desde la raíz del repositorio):
  check_terms.py                          lista local de términos + secretos sobre el árbol
  check_terms.py --staged                 igual, sobre lo preparado (contenido del índice)
  check_terms.py --message ARCHIVO        igual, sobre un mensaje de commit (ignora líneas que empiezan con #)
  check_terms.py --commits RANGO          igual, sobre los mensajes de los commits del rango
  check_terms.py --list LISTA [RUTAS...]  solo la lista indicada (se puede repetir)
  check_terms.py --ui [--staged|RUTAS...] términos de interfaz sobre las rutas de ui-paths.txt

Códigos de salida: 0 sin coincidencias, 1 con coincidencias, 2 error de configuración (falla cerrado).
Directivas en una lista, en línea propia: `# @case-sensitive` y `# @mask` (no imprime el texto encontrado).
"""
from __future__ import annotations

import argparse
import pathlib
import re
import sys
from dataclasses import dataclass, field

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "verify"))
import gitio  # noqa: E402

ROOT = gitio.ROOT
LOCAL_LIST = ROOT / ".dev" / "policy" / "terminos.txt"
ALLOWED = ROOT / ".dev" / "policy" / "permitidos.txt"
SECRETS_LIST = ROOT / "tools" / "policy" / "secret-patterns.txt"
UI_LIST = ROOT / "tools" / "policy" / "ui-terms.txt"
UI_PATHS = ROOT / "tools" / "policy" / "ui-paths.txt"
MAX_BYTES = 2_000_000
MAX_OUTPUT = 80
EXCEPTION_MARK = re.compile(r"permitido-termino:\s*\S")
# Forma de una atribución (firma, coautor, enlace de sesión). Se arma sin nombres propios y nunca se exime.
ATTRIBUTION = re.compile(r"co-?authored-by|generated (?:with|by)|ai[- ]generated|generado (?:con|por)|noreply@|\U0001F916",
                         re.IGNORECASE)


class ConfigError(Exception):
    """La configuración o una lista no se puede usar; se falla cerrado."""


@dataclass
class TermList:
    name: str
    rules: list[tuple[str, re.Pattern]] = field(default_factory=list)
    mask: bool = False


@dataclass
class Finding:
    path: str
    line: int
    category: str
    text: str


def load_list(path: pathlib.Path) -> TermList:
    if not path.is_file():
        raise ConfigError(f"falta la lista {_display(path)} (falla cerrado)")
    lines = path.read_text(encoding="utf-8").splitlines()
    case_sensitive = any(ln.strip() == "# @case-sensitive" for ln in lines)
    result = TermList(name=path.name, mask=any(ln.strip() == "# @mask" for ln in lines))
    flags = 0 if case_sensitive else re.IGNORECASE
    for n, ln in enumerate(lines, 1):
        if not ln.strip() or ln.lstrip().startswith("#"):
            continue
        if "|" not in ln:
            raise ConfigError(f"{path.name}:{n}: línea sin «categoría|expresión»")
        category, expression = ln.split("|", 1)
        try:
            result.rules.append((category.strip(), re.compile(expression, flags)))
        except re.error as e:
            raise ConfigError(f"{path.name}:{n}: expresión inválida ({e})") from e
    return result


def load_globs(path: pathlib.Path, required: bool) -> list[re.Pattern]:
    if not path.is_file():
        if required:
            raise ConfigError(f"falta {_display(path)} (falla cerrado)")
        return []
    return [gitio.glob_to_regex(ln.strip()) for ln in path.read_text(encoding="utf-8").splitlines()
            if ln.strip() and not ln.lstrip().startswith("#")]


def matches_any(path: str, globs: list[re.Pattern]) -> bool:
    return any(g.match(path) for g in globs)


def search(lists: list[TermList], text: str, path: str, exempt: list[re.Pattern], ui: bool) -> list[Finding]:
    """Busca las reglas en cada línea del texto; la línea 0 es la propia ruta."""
    findings: list[Finding] = []
    lines = [(0, path)] if path and not ui else []
    lines += list(enumerate(text.splitlines(), 1))
    for n, line in lines:
        if ui and EXCEPTION_MARK.search(line):
            continue
        for term_list in lists:
            for category, pattern in term_list.rules:
                m = pattern.search(line)
                if not m:
                    continue
                if category == "ia" and matches_any(path, exempt) and not ATTRIBUTION.search(line):
                    continue
                findings.append(Finding(path, n, category, "(oculto)" if term_list.mask else m.group(0)))
    return findings


def _decode(data: bytes | None) -> str | None:
    if data is None or len(data) > MAX_BYTES or gitio.is_binary(data):
        return None
    return data.decode("utf-8", "replace")


def _display(path: pathlib.Path) -> str:
    try:
        return path.resolve().relative_to(ROOT).as_posix()
    except ValueError:
        return str(path)


def _disk_targets(paths: list[str]) -> list[tuple[str, bytes | None]]:
    files: list[pathlib.Path] = []
    for raw in paths:
        p = pathlib.Path(raw)
        if p.is_dir():
            files += [q for q in sorted(p.rglob("*")) if q.is_file() and ".git" not in q.parts
                      and "node_modules" not in q.parts]
        elif p.is_file():
            files.append(p)
        else:
            raise ConfigError(f"no existe {raw}")
    result = []
    for f in files:
        try:
            result.append((_display(f), f.read_bytes()))
        except OSError:
            continue
    return result


def collect(args: argparse.Namespace) -> list[tuple[str, str | None]]:
    """Devuelve pares (etiqueta, texto) de lo que se va a revisar."""
    if args.message:
        p = pathlib.Path(args.message)
        if not p.is_file():
            raise ConfigError(f"no existe el mensaje {args.message}")
        text = "\n".join(ln for ln in p.read_text(encoding="utf-8", errors="replace").splitlines()
                         if not ln.startswith("#"))
        return [("mensaje", text)]
    if args.commits:
        return [(f"commit {c[:8]}", gitio.message_of(c)) for c in gitio.commits_in_range(args.commits)]
    if args.staged:
        return [(p, _decode(gitio.read_index(p))) for p in gitio.staged_paths()]
    if args.paths:
        return [(p, _decode(d)) for p, d in _disk_targets(args.paths)]
    return [(p, _decode(gitio.read_worktree(p))) for p in gitio.tree_paths()]


def run(args: argparse.Namespace) -> int:
    if args.ui and (args.message or args.commits):
        raise ConfigError("--ui no se aplica a mensajes de commit")
    if args.ui:
        lists = [load_list(UI_LIST)]
    elif args.lists:
        lists = [load_list(pathlib.Path(x)) for x in args.lists]
    else:
        lists = [load_list(LOCAL_LIST), load_list(SECRETS_LIST)]
    allowed_file = pathlib.Path(args.allow) if args.allow else ALLOWED
    exempt = load_globs(allowed_file, required=bool(args.allow))
    ui_globs = load_globs(UI_PATHS, required=True) if args.ui else []

    checked, findings = 0, []
    for label, text in collect(args):
        if text is None:
            continue
        if args.ui and not matches_any(label, ui_globs):
            continue
        checked += 1
        real_path = "" if (args.message or args.commits) else label
        for f in search(lists, text, real_path, exempt, args.ui):
            findings.append(Finding(label, f.line, f.category, f.text))
    for f in findings[:MAX_OUTPUT]:
        print(f"{f.path}:{f.line}: [{f.category}] {f.text}")
    if len(findings) > MAX_OUTPUT:
        print(f"... y {len(findings) - MAX_OUTPUT} más")
    print(f"check_terms: {checked} objetivos revisados, {len(findings)} coincidencias")
    return 1 if findings else 0


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description="Aplica listas de términos o patrones a archivos, mensajes y rangos")
    ap.add_argument("paths", nargs="*", help="archivos o carpetas; sin rutas, el árbol del repositorio")
    ap.add_argument("--list", action="append", dest="lists", help="lista a aplicar (se puede repetir)")
    ap.add_argument("--allow", help="lista de rutas con permiso para nombrar al proveedor del modelo")
    ap.add_argument("--ui", action="store_true", help="aplica la lista de términos de interfaz")
    mode = ap.add_mutually_exclusive_group()
    mode.add_argument("--staged", action="store_true", help="contenido preparado en el índice")
    mode.add_argument("--message", help="archivo con un mensaje de commit")
    mode.add_argument("--commits", help="rango de commits cuyos mensajes se revisan")
    try:
        return run(ap.parse_args(argv))
    except ConfigError as e:
        print(f"check_terms: {e}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main())
