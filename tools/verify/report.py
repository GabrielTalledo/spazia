"""Resultado de una comprobación (errores y avisos) y su presentación resumida en la salida."""
from __future__ import annotations

from dataclasses import dataclass, field

MAX_DETAIL_LINES = 25


@dataclass
class Report:
    errors: list[str] = field(default_factory=list)
    warnings: list[str] = field(default_factory=list)

    def error(self, text: str) -> None:
        self.errors.append(text)

    def warn(self, text: str) -> None:
        self.warnings.append(text)

    def extend(self, other: "Report") -> None:
        self.errors += other.errors
        self.warnings += other.warnings


def show(title: str, report: Report) -> bool:
    """Imprime el resultado de un paso y devuelve True si no tiene errores."""
    mark = "FALLO" if report.errors else "ok"
    extra = f" ({len(report.warnings)} avisos)" if report.warnings else ""
    print(f"[{mark}] {title}{extra}")
    for line in report.errors[:MAX_DETAIL_LINES]:
        print(f"    - {line}")
    if len(report.errors) > MAX_DETAIL_LINES:
        print(f"    ... y {len(report.errors) - MAX_DETAIL_LINES} errores más")
    for line in report.warnings[:5]:
        print(f"    aviso: {line}")
    return not report.errors
