"""Módulos del repositorio con proyecto propio: cuáles cambian y cómo se ejecuta su lint y sus pruebas.

Los comandos de cada módulo los fija F0 cuando exista su proyecto; mientras no exista, el módulo se omite con un aviso.
"""
from __future__ import annotations

import importlib.util
import json
import pathlib
import shutil
import subprocess
import sys

import gitio
from report import MAX_DETAIL_LINES, Report

ROOT = gitio.ROOT
MODULE_DIRS = {"backend": "backend", "frontend": "frontend", "edge": "edge", "functions": "functions",
               "infra": "infra", "loadgen": "tools/loadgen"}


def changed_modules(paths: list[str]) -> list[str]:
    found = []
    for key, folder in MODULE_DIRS.items():
        if any(p == folder or p.startswith(folder + "/") for p in paths):
            found.append(key)
    return found


def _npm_script(folder: pathlib.Path, script: str) -> list[list[str]]:
    try:
        scripts = json.loads((folder / "package.json").read_text(encoding="utf-8")).get("scripts", {})
    except (OSError, ValueError):
        return []
    return [["npm", "run", script, "--silent"]] if script in scripts else []


def module_commands(key: str, kind: str) -> list[list[str]] | None:
    """Comandos de `lint` o `test` del módulo; None si aún no tiene proyecto; los fija F0 con el proyecto real."""
    folder = ROOT / MODULE_DIRS[key]
    if key == "backend" and (folder / "pom.xml").is_file():
        mvnw = str(folder / ("mvnw.cmd" if sys.platform == "win32" else "mvnw"))
        return [[mvnw, "-q", "-B", "-ntp", "-DskipTests", "verify"]] if kind == "lint" \
            else [[mvnw, "-q", "-B", "-ntp", "test"]]
    if key in ("frontend", "functions") and (folder / "package.json").is_file():
        return _npm_script(folder, kind)
    if key in ("edge", "functions") and (folder / "pyproject.toml").is_file():
        return [["ruff", "check", "."], ["ruff", "format", "--check", "."]] if kind == "lint" \
            else [[sys.executable, "-m", "pytest", "-q"]]
    if key == "infra" and next(folder.rglob("*.tf"), None) is not None:
        return [["tofu", "fmt", "-check", "-recursive"]] if kind == "lint" else []
    if key == "loadgen" and (folder / "go.mod").is_file():
        return [["go", "vet", "./..."]] if kind == "lint" else [["go", "test", "./..."]]
    return None


def _tool_available(argv: list[str]) -> str | None:
    """Ruta resuelta del ejecutable, o None si falta (para `python -m modulo`, si el módulo no está instalado)."""
    if argv[0] == sys.executable:
        return argv[0] if importlib.util.find_spec(argv[2]) else None
    return shutil.which(argv[0])


def run_modules(kind: str, paths: list[str], strict: bool) -> Report:
    report = Report()
    for key in changed_modules(paths):
        commands = module_commands(key, kind)
        if commands is None:
            report.warn(f"{key}: sin proyecto todavía; se omite {kind}")
            continue
        for argv in commands:
            tool = _tool_available(argv)
            if tool is None:
                (report.error if strict else report.warn)(f"{key}: falta la herramienta «{argv[0]}»; se omite {kind}")
                continue
            result = subprocess.run([tool, *argv[1:]], cwd=ROOT / MODULE_DIRS[key], capture_output=True,
                                    text=True, encoding="utf-8", errors="replace", timeout=900, check=False)
            if result.returncode != 0:
                tail = (result.stdout + result.stderr).strip().splitlines()[-MAX_DETAIL_LINES:]
                report.error(f"{key}: «{' '.join(argv[:3])}» terminó con {result.returncode}")
                report.errors += [f"    {ln}" for ln in tail]
    return report
