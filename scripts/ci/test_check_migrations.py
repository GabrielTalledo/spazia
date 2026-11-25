"""Prueba de los controles de migraciones (SPEC-006 R44): el árbol real pasa y cada infracción se rechaza.

Uso: python -X utf8 scripts/ci/test_check_migrations.py
"""
from __future__ import annotations

import pathlib
import sys
import tempfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import check_migrations as cm  # noqa: E402

BAD_AUDIT = {
    "DELETE": "DELETE FROM audit_log WHERE ts < now();",
    "UPDATE": "UPDATE public.audit_log SET detail = null;",
    "TRUNCATE": "TRUNCATE TABLE audit_log;",
    "DROP": "DROP TABLE audit_log_p2026_01;",
    "DETACH": "ALTER TABLE audit_log DETACH PARTITION audit_log_p2026_01;",
}
GOOD_AUDIT = "-- DELETE FROM audit_log (comentario)\nREVOKE UPDATE, DELETE ON audit_log FROM spazia_app;\nDELETE FROM app_log;"


def run(files: dict[str, str]) -> int:
    with tempfile.TemporaryDirectory() as tmp:
        root = pathlib.Path(tmp)
        for name, content in files.items():
            target = root / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(content, encoding="utf-8")
        return cm.main(["check_migrations.py", str(root)])


def main() -> int:
    failures = []
    if cm.main(["check_migrations.py"]) != 0:
        failures.append("las migraciones reales no pasan el control")
    base = {"shared/V1_01__shared_init.sql": "CREATE TABLE app_log (a int);"}
    if run({**base, "audit/V1_15__audit_init.sql": GOOD_AUDIT}) != 0:
        failures.append("rechazó un texto permitido (comentario, REVOKE, otra tabla)")
    for verb, sql in BAD_AUDIT.items():
        if run({**base, "audit/V2_01__audit_fix.sql": sql}) == 0:
            failures.append(f"no se rechazó {verb} sobre audit_log")
    if run({**base, "shared/V1_02__shared_more.sql": "CREATE TABLE x (a int);"}) == 0:
        failures.append("no se rechazó una segunda V1_* del módulo")
    if run({"shared/V1_03__shared_init.sql": "CREATE TABLE x (a int);"}) == 0:
        failures.append("no se rechazó un número fuera del orden de §8")
    if run({"extra/V1_01__extra_init.sql": "CREATE TABLE x (a int);"}) == 0:
        failures.append("no se rechazó un módulo desconocido con tablas")
    for f in failures:
        print(f"FALLA: {f}")
    print("test_check_migrations: " + ("con fallos" if failures else "correcto"))
    return 1 if failures else 0


if __name__ == "__main__":
    sys.exit(main())
