"""Push seguro: único camino para subir una rama, en nueve pasos que se detienen en el primer fallo.

Uso (se invoca con `scripts/safe-push.sh` o `scripts/safe-push.ps1`):
  safe_push.py [--remote NOMBRE] [--check-only]    corre los pasos 1 a 9 (con --check-only, solo del 1 al 8)
  safe_push.py check-mark [--sha SHA]... [--consume]   lo usa el hook pre-push: comprueba la marca del paso 9

Pasos: 1 árbol limpio, rama distinta de main y hooks de Git activos · 2 formato y lint · 3 pruebas dirigidas · 4 secretos ·
5 términos vetados · 6 términos de interfaz · 7 no-copia del prototipo (acepta solo lo importado de frontend/, DLT-029) ·
8 controles de pruebas y extensión local · 9 push con la marca que exige el hook pre-push.

La marca es un nonce aleatorio que solo conoce este proceso (variable de entorno SAFE_PUSH_TOKEN) y un archivo dentro
del directorio de Git con ese nonce, la hora y el commit que se sube; vale 120 segundos y el hook pre-push la borra al
usarla. Sin el nonce en el entorno y en el archivo, el hook rechaza el push. No lleva firma (HMAC): quien pueda escribir
bajo `.git/` y leer el entorno del proceso podría falsificarla; la guardia del taller niega escribir bajo `.git/`.
Extensión local opcional: `.dev/policy/pre-push-local.py --range A..B` (salida distinta de 0 = rechazo).
"""
from __future__ import annotations

import argparse
import json
import os
import secrets
import shutil
import subprocess
import sys
import time

import gitio
import modules
import verify

ROOT = gitio.ROOT
POLICY = verify.POLICY
PROTECTED_BRANCHES = ("main", "master")
MARK_NAME = "safe-push.mark"
MARK_TTL_SECONDS = 120
HOOKS_PATH = ".githooks"
TOKEN_VARIABLE = "SAFE_PUSH_TOKEN"
COPY_TOOL = ROOT / ".dev" / "fabrica" / "herramientas" / "no_copia.py"
LOCAL_EXTENSION = ROOT / ".dev" / "policy" / "pre-push-local.py"
ZERO_SHA = "0" * 40


def _run(argv: list[str]) -> tuple[int, list[str]]:
    result = subprocess.run(argv, cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace",
                            check=False)
    return result.returncode, (result.stdout + result.stderr).strip().splitlines()


def step_clean_tree(_range: str) -> verify.Report:
    report = verify.Report()
    branch = gitio.current_branch()
    if branch in PROTECTED_BRANCHES or not branch:
        report.error(f"estás en «{branch or 'HEAD suelto'}»: crea una rama feat/<fase>-<tema> "
                     "(o fix/, docs/, chore/) y vuelve a ejecutar")
    dirty = gitio.out("status", "--porcelain").splitlines()
    if dirty:
        report.error(f"el árbol no está limpio ({len(dirty)} archivos con cambios sin confirmar)")
    hooks = gitio.out("config", "--get", "core.hooksPath")
    if hooks != HOOKS_PATH:
        report.error(f"core.hooksPath vale «{hooks or 'sin definir'}» y debe valer «{HOOKS_PATH}»: sin eso los hooks "
                     f"de Git no corren; ejecuta git config core.hooksPath {HOOKS_PATH}")
    return report


def step_lint(commit_range: str) -> verify.Report:
    paths = gitio.range_paths(commit_range) if commit_range else gitio.tree_paths()
    return modules.run_modules("lint", paths, strict=False)


def step_tests(commit_range: str) -> verify.Report:
    paths = gitio.range_paths(commit_range) if commit_range else gitio.tree_paths()
    return modules.run_modules("test", paths, strict=False)


def step_secrets(_range: str) -> verify.Report:
    if shutil.which("gitleaks"):
        report = verify.Report()
        code, lines = _run(["gitleaks", "detect", "--source", str(ROOT), "--no-banner", "--redact"])
        if code != 0:
            report.error("gitleaks encontró posibles secretos")
            report.errors += [f"    {ln}" for ln in lines[-verify.MAX_DETAIL_LINES:]]
        return report
    return verify.run_policy(["--list", str(POLICY / "secret-patterns.txt")])


def step_terms(commit_range: str) -> verify.Report:
    report = verify.run_policy([])
    if commit_range:
        report.extend(verify.run_policy(["--commits", commit_range]))
    return report


def step_ui_terms(_range: str) -> verify.Report:
    return verify.run_policy(["--ui"])


def step_no_copy(_range: str) -> verify.Report:
    report = verify.Report()
    if not COPY_TOOL.is_file():
        report.error("falta la herramienta de no-copia del prototipo (falla cerrado)")
        return report
    code, lines = _run([sys.executable, "-X", "utf8", str(COPY_TOOL), "verificar"])
    if code != 0:
        report.error(f"no-copia terminó con {code}: solo se acepta lo de frontend/ registrado en "
                     ".dev/policy/frontend_importados.csv")
        report.errors += [f"    {ln}" for ln in lines[-verify.MAX_DETAIL_LINES:]]
    return report


def step_test_controls(commit_range: str) -> verify.Report:
    report = verify.check_controls(commit_range or None, None)
    if LOCAL_EXTENSION.is_file():
        code, lines = _run([sys.executable, "-X", "utf8", str(LOCAL_EXTENSION), "--range", commit_range])
        if code != 0:
            report.error(f"la extensión local rechazó el push (salida {code})")
            report.errors += [f"    {ln}" for ln in lines[-verify.MAX_DETAIL_LINES:]]
    return report


STEPS = (
    ("árbol limpio y rama distinta de main", step_clean_tree),
    ("formato y lint de los módulos con cambios", step_lint),
    ("pruebas dirigidas de los módulos con cambios", step_tests),
    ("escaneo de secretos", step_secrets),
    ("términos vetados en archivos y mensajes", step_terms),
    ("términos de interfaz", step_ui_terms),
    ("no-copia del prototipo", step_no_copy),
    ("controles de pruebas y extensión local", step_test_controls),
)


def mark_path():
    return gitio.git_dir() / MARK_NAME


def create_mark() -> str:
    """Escribe la marca con un nonce aleatorio, la hora y el commit actual; devuelve el nonce para el entorno."""
    nonce = secrets.token_hex(16)
    data = {"nonce": nonce, "head": gitio.out("rev-parse", "HEAD"), "time": time.time()}
    mark_path().write_text(json.dumps(data), encoding="utf-8")
    return nonce


def check_mark(shas: list[str] | None = None, consume: bool = False) -> tuple[bool, str]:
    """Comprueba la marca del paso 9: nonce del entorno, vigencia y commits que se suben.

    Con `consume`, una comprobación válida borra la marca: sirve para un solo push. Una comprobación fallida la deja,
    para que un intento ajeno durante la ventana no anule el push legítimo que está en curso.
    """
    nonce = os.environ.get(TOKEN_VARIABLE, "")
    try:
        data = json.loads(mark_path().read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return False, "no hay marca de safe-push; sube con scripts/safe-push.sh (o .ps1)"
    if not nonce or not secrets.compare_digest(nonce, str(data.get("nonce", ""))):
        return False, "la marca de safe-push no coincide; sube con scripts/safe-push.sh (o .ps1)"
    if time.time() - float(data.get("time", 0)) > MARK_TTL_SECONDS:
        return False, "la marca de safe-push venció (vale 120 s); vuelve a ejecutar scripts/safe-push"
    if any(sha != data.get("head") for sha in shas or []):
        return False, "el commit que se sube no es el que verificó safe-push"
    if consume:
        mark_path().unlink(missing_ok=True)
    return True, ""


def push(remote: str) -> verify.Report:
    report = verify.Report()
    if remote not in gitio.out("remote").split():
        report.error(f"no existe el remoto «{remote}» (agrégalo con git remote add)")
        return report
    branch = gitio.current_branch()
    token = create_mark()
    try:
        env = {**os.environ, TOKEN_VARIABLE: token}
        result = subprocess.run(["git", "-C", str(ROOT), "push", "--set-upstream", remote, branch], env=env,
                                check=False)
        if result.returncode != 0:
            report.error(f"git push terminó con {result.returncode}")
    finally:
        mark_path().unlink(missing_ok=True)
    return report


def run_all(remote: str, check_only: bool) -> int:
    commit_range = verify.default_range()
    total = 9
    for number, (title, step) in enumerate(STEPS, 1):
        if not verify.show(f"{number}/{total} {title}", step(commit_range)):
            print(f"safe-push: detenido en el paso {number}; corrige y vuelve a ejecutar")
            return 1
    if check_only:
        print("safe-push: pasos 1 a 8 correctos (--check-only: no se sube nada)")
        return 0
    if not verify.show(f"9/{total} push con marca", push(remote)):
        print("safe-push: detenido en el paso 9")
        return 1
    print("safe-push: rama subida")
    return 0


def main(argv: list[str] | None = None) -> int:
    for stream in (sys.stdout, sys.stderr):
        stream.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description="Push seguro en nueve pasos")
    ap.add_argument("action", nargs="?", choices=["check-mark"], help="check-mark: lo usa el hook pre-push")
    ap.add_argument("--remote", default="origin", help="remoto al que se sube (por defecto origin)")
    ap.add_argument("--check-only", action="store_true", help="corre los pasos 1 a 8 y no sube nada")
    ap.add_argument("--sha", action="append", default=[], help="commit que se sube; se repite por referencia "
                                                                "(solo check-mark)")
    ap.add_argument("--consume", action="store_true", help="borra la marca si es válida (solo check-mark)")
    args = ap.parse_args(argv)
    if args.action == "check-mark":
        ok, reason = check_mark(args.sha, args.consume)
        if not ok:
            print(f"pre-push: {reason}", file=sys.stderr)
        return 0 if ok else 1
    return run_all(args.remote, args.check_only)


if __name__ == "__main__":
    sys.exit(main())
