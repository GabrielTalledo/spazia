"""Controles de la CI sobre las migraciones (SPEC-001 R11 d, ADR-0002 §7, SPEC-006 R44).

(a) Ninguna migración modifica, borra, trunca ni desacopla `audit_log` o sus particiones (auditoría de solo inserción).
(b) Cada módulo tiene a lo sumo una `V1_<nn>__<módulo>_init.sql`, en la carpeta de su módulo y con el número de data-model §8.
Uso: python -X utf8 scripts/ci/check_migrations.py [carpeta de migraciones]
"""
from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
DEFAULT = ROOT / "backend" / "src" / "main" / "resources" / "db" / "migration"

# Orden topológico de data-model §8.
ORDER = {"shared": 1, "space": 2, "identity": 3, "devices": 4, "telemetry": 5, "occupancy": 6, "booking": 7,
         "alerting": 8, "notification": 9, "scheduling": 10, "reporting": 11, "operations": 12,
         "integration": 13, "assistant": 14, "audit": 15, "recommendation": 16}

AUDIT = r'(?:public\.)?"?audit_log(?:_p\w*|_default)?"?(?![\w])'
FORBIDDEN = [
    ("UPDATE", re.compile(rf"\bUPDATE\s+(?:ONLY\s+)?{AUDIT}", re.I)),
    ("DELETE", re.compile(rf"\bDELETE\s+FROM\s+(?:ONLY\s+)?{AUDIT}", re.I)),
    ("TRUNCATE", re.compile(rf"\bTRUNCATE\s+(?:TABLE\s+)?(?:ONLY\s+)?{AUDIT}", re.I)),
    ("DROP", re.compile(rf"\bDROP\s+TABLE\s+(?:IF\s+EXISTS\s+)?{AUDIT}", re.I)),
    ("DROP", re.compile(rf"\bDROP\s+TRIGGER\s+(?:IF\s+EXISTS\s+)?\S+\s+ON\s+{AUDIT}", re.I)),
    ("DETACH", re.compile(rf"\bALTER\s+TABLE\s+(?:IF\s+EXISTS\s+)?(?:ONLY\s+)?{AUDIT}\s+DETACH\b", re.I)),
    ("DETACH", re.compile(rf"\bDETACH\s+PARTITION\s+{AUDIT}", re.I)),
]
V1_NAME = re.compile(r"^V1_(\d{2})__([a-z]+)_init\.sql$")


def strip_comments(sql: str) -> str:
    sql = re.sub(r"/\*.*?\*/", " ", sql, flags=re.S)
    return re.sub(r"--[^\n]*", " ", sql)


def check_audit(path: pathlib.Path, root: pathlib.Path) -> list[str]:
    errors = []
    text = strip_comments(path.read_text(encoding="utf-8"))
    for verb, pattern in FORBIDDEN:
        if pattern.search(text):
            errors.append(f"{path.relative_to(root)}: {verb} sobre audit_log o sus particiones (auditoría de solo inserción)")
    return errors


def check_layout(root: pathlib.Path) -> list[str]:
    errors = []
    for module_dir in sorted(p for p in root.iterdir() if p.is_dir()):
        module = module_dir.name
        v1 = [f for f in module_dir.glob("V1_*.sql")]
        if len(v1) > 1:
            errors.append(f"{module}: más de una migración V1_* ({', '.join(sorted(f.name for f in v1))})")
        creates_tables = any(re.search(r"\bCREATE\s+(?:UNLOGGED\s+)?TABLE\b", strip_comments(f.read_text(encoding="utf-8")), re.I)
                             for f in module_dir.glob("*.sql"))
        if module not in ORDER:
            if creates_tables or v1:
                errors.append(f"{module}: módulo sin lugar en el orden de data-model §8")
            continue
        for f in v1:
            m = V1_NAME.match(f.name)
            if not m or m.group(2) != module:
                errors.append(f"{module}/{f.name}: el nombre debe ser V1_{ORDER[module]:02d}__{module}_init.sql")
            elif int(m.group(1)) != ORDER[module]:
                errors.append(f"{module}/{f.name}: número {m.group(1)}; data-model §8 le asigna {ORDER[module]:02d}")
    return errors


def main(argv: list[str]) -> int:
    root = pathlib.Path(argv[1]).resolve() if len(argv) > 1 else DEFAULT
    if not root.is_dir():
        print(f"check_migrations: no existe {root}")
        return 2
    errors = check_layout(root)
    for path in sorted(root.rglob("*.sql")):
        errors += check_audit(path, root)
    for e in errors:
        print(f"check_migrations: {e}")
    if not errors:
        print(f"check_migrations: correcto ({len(list(root.rglob('*.sql')))} archivos)")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
