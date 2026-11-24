"""Controles de autoría y atribución de la CI: autor de cada commit y atribución en mensajes, título y cuerpo del PR.

Uso (desde la raíz del repositorio):
  ci_checks.py --range A..B [--author NOMBRE] [--text-env VARIABLE]...

Revisa los commits sin fusiones del rango: su autor debe ser NOMBRE y su mensaje no puede llevar una forma de
atribución (la regex de `tools/policy/check_terms.py`). Cada `--text-env` nombra una variable de entorno cuyo valor
(título o cuerpo del PR) se revisa igual; así el texto nunca se interpola en el shell. Si el origen del rango no existe
(primer push, historia reescrita), se revisa solo el commit final y se avisa.
Códigos de salida: 0 sin hallazgos, 1 con hallazgos.
"""
from __future__ import annotations

import argparse
import os
import pathlib
import sys

import gitio

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[1] / "policy"))
import check_terms  # noqa: E402

MAX_LINES = 20
FIELD, RECORD = "\x1f", "\x1e"


def effective_revisions(commit_range: str) -> tuple[list[str], str]:
    """Argumentos de `git log` para el rango y una nota; sin origen válido, solo el commit final."""
    start, sep, end = commit_range.partition("..")
    if not sep:
        return ["-1", commit_range], "el rango no tiene origen; se revisa solo el último commit"
    if start and set(start) != {"0"} and gitio.ref_exists(f"{start}^{{commit}}"):
        return [commit_range], ""
    return ["-1", end or "HEAD"], f"el origen «{start[:12]}» no existe; se revisa solo el último commit"


def read_commits(revisions: list[str]) -> list[tuple[str, str, str]]:
    """Commits sin fusiones como (sha, autor, mensaje)."""
    result = gitio.git("log", "--no-merges", f"--format=%H{FIELD}%an{FIELD}%B{RECORD}", *revisions)
    if result.returncode != 0:
        return []
    commits = []
    for record in result.stdout.decode("utf-8", "replace").split(RECORD):
        if record.strip():
            sha, author, message = record.lstrip("\n").split(FIELD, 2)
            commits.append((sha, author, message))
    return commits


def find_problems(commits: list[tuple[str, str, str]], author: str, texts: dict[str, str]) -> list[str]:
    problems = []
    for sha, name, message in commits:
        if author and name != author:
            problems.append(f"{sha[:8]}: el autor «{name}» no es «{author}»")
        hit = check_terms.ATTRIBUTION.search(message)
        if hit:
            problems.append(f"{sha[:8]}: el mensaje lleva una atribución («{hit.group(0)}»)")
    for label, text in texts.items():
        hit = check_terms.ATTRIBUTION.search(text)
        if hit:
            problems.append(f"{label}: lleva una atribución («{hit.group(0)}»)")
    return problems


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description="Autor y atribución en los commits y el texto del PR")
    ap.add_argument("--range", required=True, dest="commit_range", help="rango A..B de commits que se revisan")
    ap.add_argument("--author", default="", help="nombre de autor que deben tener todos los commits")
    ap.add_argument("--text-env", action="append", default=[], metavar="VARIABLE",
                    help="variable de entorno con un texto que también se revisa (título o cuerpo del PR)")
    args = ap.parse_args(argv)
    revisions, note = effective_revisions(args.commit_range)
    commits = read_commits(revisions)
    texts = {f"texto del PR ({name})": os.environ.get(name, "") for name in args.text_env}
    problems = find_problems(commits, args.author, texts)
    if note:
        print(f"ci_checks: aviso: {note}")
    print(f"ci_checks: {len(commits)} commits y {len(texts)} textos revisados, {len(problems)} hallazgos")
    for line in problems[:MAX_LINES]:
        print(f"ci_checks: {line}")
    if len(problems) > MAX_LINES:
        print(f"ci_checks: +{len(problems) - MAX_LINES} más")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
