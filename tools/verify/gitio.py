"""Acceso a Git compartido por las herramientas de verificación: rutas, contenidos y diferencias.

Concentra las llamadas a `git` para que `verify.py`, `safe_push.py` y `check_terms.py` lean lo preparado,
un rango de commits o el árbol de trabajo de la misma forma.
"""
from __future__ import annotations

import pathlib
import re
import subprocess
from dataclasses import dataclass, field

ROOT = pathlib.Path(__file__).resolve().parents[2]


def git(*args: str, input_data: bytes | None = None) -> subprocess.CompletedProcess:
    """Ejecuta git en la raíz del repositorio y devuelve el resultado con la salida en bytes."""
    return subprocess.run(["git", "-c", "core.quotepath=false", "-C", str(ROOT), *args],
                          input=input_data, capture_output=True, check=False)


def out(*args: str) -> str:
    """Salida estándar de git como texto sin el salto final; vacía si el comando falla."""
    result = git(*args)
    return result.stdout.decode("utf-8", "replace").rstrip("\n") if result.returncode == 0 else ""


def has_commits() -> bool:
    return git("rev-parse", "--verify", "-q", "HEAD").returncode == 0


def ref_exists(ref: str) -> bool:
    return git("rev-parse", "--verify", "-q", ref).returncode == 0


def git_dir() -> pathlib.Path:
    """Directorio `.git` real (también dentro de un árbol de trabajo enlazado)."""
    text = out("rev-parse", "--absolute-git-dir")
    return pathlib.Path(text) if text else ROOT / ".git"


def current_branch() -> str:
    """Nombre de la rama actual, también cuando aún no hay commits; vacío con HEAD suelto."""
    return out("symbolic-ref", "--short", "-q", "HEAD")


def glob_to_regex(pattern: str) -> re.Pattern:
    """Convierte un glob (`*`, `**`, `?`) sobre rutas con `/` en una expresión regular anclada."""
    result, i = "", 0
    while i < len(pattern):
        if pattern.startswith("**/", i):
            result, i = result + "(?:.*/)?", i + 3
        elif pattern.startswith("**", i):
            result, i = result + ".*", i + 2
        elif pattern[i] == "*":
            result, i = result + "[^/]*", i + 1
        elif pattern[i] == "?":
            result, i = result + "[^/]", i + 1
        else:
            result, i = result + re.escape(pattern[i]), i + 1
    return re.compile(result + r"\Z")


def exclusion_patterns() -> list[re.Pattern]:
    """Patrones de `.git/info/exclude` (rutas locales que no entran al repositorio), con sintaxis de gitignore."""
    file = git_dir() / "info" / "exclude"
    if not file.is_file():
        return []
    patterns = []
    for line in file.read_text(encoding="utf-8", errors="replace").splitlines():
        line = line.strip()
        if not line or line.startswith(("#", "!")):
            continue
        is_dir = line.endswith("/")
        core = line.strip("/")
        anchored = line.startswith("/") or "/" in core
        tail = r"/.*" if is_dir else r"(?:/.*)?"
        base = glob_to_regex(core).pattern[:-2]
        patterns.append(re.compile(("" if anchored else r"(?:.*/)?") + base + tail + r"\Z"))
    return patterns


def _nul_list(result: subprocess.CompletedProcess) -> list[str]:
    if result.returncode != 0:
        return []
    return [p for p in result.stdout.decode("utf-8", "replace").split("\0") if p]


def tree_paths() -> list[str]:
    """Archivos versionados y no versionados que no están ignorados (lo que entraría al repositorio)."""
    return sorted(set(_nul_list(git("ls-files", "-z", "-c", "-o", "--exclude-standard"))))


def staged_paths(diff_filter: str = "ACMR") -> list[str]:
    return _nul_list(git("diff", "--cached", "--name-only", "-z", f"--diff-filter={diff_filter}"))


def range_paths(commit_range: str) -> list[str]:
    """Archivos que cambian en un rango `A..B`; con un solo commit (sin `..`), todos los archivos versionados."""
    if ".." in commit_range:
        return _nul_list(git("diff", "--name-only", "-z", "--diff-filter=ACMR", commit_range))
    return _nul_list(git("ls-files", "-z"))


def read_index(path: str) -> bytes | None:
    result = git("show", f":{path}")
    return result.stdout if result.returncode == 0 else None


def read_worktree(path: str) -> bytes | None:
    try:
        return (ROOT / path).read_bytes()
    except OSError:
        return None


def commits_in_range(commit_range: str) -> list[str]:
    """Commits sin fusiones del rango, del más antiguo al más reciente."""
    return list(reversed(out("rev-list", "--no-merges", commit_range).split())) if commit_range else []


def message_of(commit: str) -> str:
    return out("log", "-1", "--format=%B", commit)


@dataclass
class Change:
    """Cambio de un archivo en un commit o en lo preparado, con sus líneas añadidas y quitadas."""
    path: str
    status: str = "M"                      # A, M, D o R
    old_path: str = ""
    added: list[tuple[int, str]] = field(default_factory=list)
    removed: list[str] = field(default_factory=list)


_HUNK = re.compile(r"^@@ -\d+(?:,\d+)? \+(\d+)(?:,\d+)? @@")


def _strip_prefix(text: str) -> str:
    text = text.split("\t")[0]
    return text[2:] if text[:2] in ("a/", "b/") else text


def parse_diff(text: str) -> list[Change]:
    """Convierte la salida de `git diff -U0` en cambios por archivo."""
    changes: list[Change] = []
    current: Change | None = None
    in_hunk = False
    n = 0
    for line in text.splitlines():
        if line.startswith("diff --git "):
            current = Change(path="")
            changes.append(current)
            in_hunk = False
            m = re.match(r"diff --git a/(.*) b/(.*)$", line)
            if m and m.group(1) == m.group(2):
                current.path = m.group(2)
            continue
        if current is None:
            continue
        if not in_hunk:
            if line.startswith("new file mode"):
                current.status = "A"
            elif line.startswith("deleted file mode"):
                current.status = "D"
            elif line.startswith("rename from "):
                current.status, current.old_path = "R", line[12:]
            elif line.startswith("rename to "):
                current.path = line[10:]
            elif line.startswith("--- ") and line != "--- /dev/null" and current.status == "D":
                current.path = _strip_prefix(line[4:])
            elif line.startswith("+++ ") and line != "+++ /dev/null":
                current.path = _strip_prefix(line[4:])
            elif line.startswith("--- ") and line != "--- /dev/null" and not current.path:
                current.path = _strip_prefix(line[4:])
            m = _HUNK.match(line)
            if m:
                in_hunk, n = True, int(m.group(1))
            continue
        m = _HUNK.match(line)
        if m:
            n = int(m.group(1))
        elif line.startswith("+"):
            current.added.append((n, line[1:]))
            n += 1
        elif line.startswith("-"):
            current.removed.append(line[1:])
    return [c for c in changes if c.path]


def staged_changes() -> list[Change]:
    result = git("diff", "--cached", "-U0", "-M", "--no-color", "--no-ext-diff")
    return parse_diff(result.stdout.decode("utf-8", "replace"))


def commit_changes(commit: str) -> list[Change]:
    result = git("show", "--format=", "-U0", "-M", "--no-color", "--no-ext-diff", commit)
    return parse_diff(result.stdout.decode("utf-8", "replace"))


def is_binary(data: bytes) -> bool:
    return b"\0" in data[:8000]
