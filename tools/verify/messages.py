"""Mensajes de commit y controles contra el juego de pruebas aplicados a lo preparado o a un rango de commits."""
from __future__ import annotations

import pathlib
import re

import gitio
import suite_controls
from report import Report

COMMIT_TYPES = "feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert"
HEADER = re.compile(rf"^(?:{COMMIT_TYPES})(?:\([a-z0-9][a-z0-9._/-]*\))?!?: \S.*$")


def check_controls(commit_range: str | None, message_file: str | None) -> Report:
    """Controles contra el juego de pruebas sobre lo preparado o sobre los commits de un rango."""
    report = Report()
    if commit_range:
        for commit in gitio.commits_in_range(commit_range):
            cases = suite_controls.evaluate(gitio.commit_changes(commit))
            if cases and not suite_controls.decision_recorded(gitio.message_of(commit)):
                report.error(f"commit {commit[:8]}: casos marcados sin línea «Decisión:» con el ID del requisito")
                report.errors += [f"    {c}" for c in cases]
        return report
    cases = suite_controls.evaluate(gitio.staged_changes())
    if not cases:
        return report
    if message_file:
        text = pathlib.Path(message_file).read_text(encoding="utf-8", errors="replace")
        if not suite_controls.decision_recorded(text):
            report.error("casos marcados: el mensaje debe incluir «Decisión: ... (ID del requisito)»")
            report.errors += [f"    {c}" for c in cases]
    else:
        for c in cases:
            report.warn(f"{c} (el mensaje del commit deberá citar la «Decisión:» del qa)")
    return report


def check_message(file: str) -> Report:
    report = Report()
    path = pathlib.Path(file)
    if not path.is_file():
        report.error(f"no existe el mensaje {file}")
        return report
    lines = [ln.rstrip() for ln in path.read_text(encoding="utf-8", errors="replace").splitlines()
             if not ln.startswith("#")]
    while lines and not lines[0].strip():
        lines.pop(0)
    if not lines:
        report.error("mensaje vacío")
        return report
    first = lines[0]
    automatic = first.startswith(("Merge ", 'Revert "', "fixup! ", "squash! "))
    if not automatic:
        if not HEADER.match(first):
            report.error("la primera línea debe ser «tipo(ámbito): descripción» "
                         f"con tipo en {COMMIT_TYPES.replace('|', ', ')}")
        if len(first) > 72:
            report.error(f"la primera línea tiene {len(first)} caracteres (máximo 72)")
        if len(lines) > 1 and lines[1].strip():
            report.error("la segunda línea debe quedar en blanco")
    report.extend(check_controls(None, file))
    return report
