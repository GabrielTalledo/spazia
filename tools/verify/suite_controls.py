"""Controles contra el juego de pruebas: detecta cambios que debilitan las pruebas en vez de arreglar el código.

Casos que se marcan (ver la política de pruebas):
  deleted-test                   se borra un archivo de prueba;
  skip-marker                    se añade una marca que desactiva una prueba (@Disabled, .skip(, xfail, ...);
  fewer-assertions               un archivo de prueba queda con menos aserciones que antes;
  expectation-and-code           en el mismo cambio se modifica una expectativa y el código que prueba.

Un caso marcado no bloquea por sí solo: exige una línea «Decisión:» en el mensaje del commit, con el ID del
requisito (INV, RF, RNF, FE, SPEC, PV, CP u OC), escrita a partir de la decisión del equipo de calidad.
"""
from __future__ import annotations

import pathlib
import re
from dataclasses import dataclass

import gitio

# Rutas que se consideran archivos de prueba.
_TEST_PATTERNS = [gitio.glob_to_regex(p) for p in (
    "**/src/test/**", "**/*Test.java", "**/*Tests.java", "**/*IT.java",
    "**/*.test.ts", "**/*.test.tsx", "**/*.test.js", "**/*.spec.ts", "**/*.spec.tsx", "**/*.spec.js",
    "**/__tests__/**", "**/test_*.py", "**/*_test.py", "**/tests/**/*.py", "**/*_test.go",
    "tools/acceptance/**",
)]

# Marcas que desactivan una prueba.
SKIP_MARKERS = re.compile(
    r"@Disabled\b|@Ignore\b|\.skip\(|\b(?:it|test|describe)\.only\b|\bx(?:it|describe|test)\(|"
    r"pytest\.mark\.skip|pytest\.skip\(|\bxfail\b|\bt\.Skip(?:Now)?\(|test\.fixme\("
)

# Líneas que comprueban un resultado.
ASSERTION = re.compile(
    r"\bassert\w*\s*[(.]|\bassert\s|\bexpect\s*\(|\.should\b|\bverify\s*\(|\.toBe\w*\(|\.toEqual\(|"
    r"\.toHaveBeen|\.toThrow|\bassertThat\b|\bt\.(?:Error|Fatal)f?\(|\brequire\.\w+\(|\bpytest\.raises\b|\.andExpect\("
)

# La línea del mensaje que cita la decisión del equipo de calidad con el ID del requisito.
DECISION = re.compile(r"^\s*Decisi[oó]n(?:\s+del\s+qa)?\s*:.*\b(?:INV|RF|RNF|FE|SPEC|PV|CP|OC)-\d+",
                      re.IGNORECASE | re.MULTILINE)

_NAME_SUFFIXES = ("tests", "test", "it")


@dataclass(frozen=True)
class Case:
    path: str
    kind: str
    detail: str

    def __str__(self) -> str:
        return f"{self.path}: [{self.kind}] {self.detail}"


def is_test_file(path: str) -> bool:
    return any(p.match(path) for p in _TEST_PATTERNS)


def decision_recorded(message: str) -> bool:
    return bool(DECISION.search(message))


def _stem(path: str) -> str:
    """Nombre base de un archivo de prueba o de código, sin marcas de prueba, para emparejarlos."""
    name = pathlib.PurePosixPath(path).stem.lower()
    for mark in (".test", ".spec"):
        if name.endswith(mark):
            return name[: -len(mark)]
    if name.startswith("test_"):
        return name[5:]
    if name.endswith("_test"):
        return name[:-5]
    for suffix in _NAME_SUFFIXES:
        if name.endswith(suffix) and len(name) > len(suffix):
            return name[: -len(suffix)]
    return name


def _normal(line: str) -> str:
    return re.sub(r"\s+", " ", line).strip()


def evaluate(changes: list[gitio.Change]) -> list[Case]:
    """Aplica los cuatro controles a los cambios de un commit o de lo preparado."""
    cases: list[Case] = []
    tests = [c for c in changes if is_test_file(c.path)]
    code_stems = {_stem(c.path) for c in changes if not is_test_file(c.path) and c.status != "D"}
    for change in tests:
        if change.status == "D":
            cases.append(Case(change.path, "deleted-test", "se borra un archivo de prueba"))
            continue
        for _, line in change.added:
            if SKIP_MARKERS.search(line):
                cases.append(Case(change.path, "skip-marker", _normal(line)[:80]))
        before = [_normal(x) for x in change.removed if ASSERTION.search(x)]
        after = [_normal(x) for _, x in change.added if ASSERTION.search(x)]
        if len(before) > len(after):
            cases.append(Case(change.path, "fewer-assertions",
                              f"{len(before)} aserciones antes, {len(after)} después"))
        modified = [a for a in before if a not in after]
        if modified and after and _stem(change.path) in code_stems:
            cases.append(Case(change.path, "expectation-and-code",
                              "cambia una expectativa y el código que prueba en el mismo cambio"))
    return cases
