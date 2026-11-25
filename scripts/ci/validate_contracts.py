"""Valida los contratos de `contracts/`: JSON legible, esquemas contra el metaesquema 2020-12 y YAML legible (D-21, CP-01).

Usa solo la biblioteca estándar; si `jsonschema` o `yaml` están instalados (CI) añade la validación de metaesquema y de YAML.
El arnés de ejemplos válidos e inválidos lo agrega el lote de contratos (SPEC-002).
Uso: python -X utf8 scripts/ci/validate_contracts.py [carpeta]
"""
from __future__ import annotations

import json
import pathlib
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
SCHEMA_2020 = "https://json-schema.org/draft/2020-12/schema"


def main(argv: list[str]) -> int:
    base = pathlib.Path(argv[0]) if argv else ROOT / "contracts"
    try:
        import jsonschema
    except ImportError:
        jsonschema = None
    try:
        import yaml
    except ImportError:
        yaml = None

    errors: list[str] = []
    counts = {"json": 0, "schema": 0, "yaml": 0}
    for path in sorted(base.rglob("*")):
        if path.suffix not in (".json", ".yaml", ".yml") or not path.is_file():
            continue
        rel = path.relative_to(base).as_posix()
        text = path.read_text(encoding="utf-8")
        if path.suffix == ".json":
            counts["json"] += 1
            try:
                doc = json.loads(text)
            except json.JSONDecodeError as exc:
                errors.append(f"{rel}: JSON inválido ({exc})")
                continue
            # Los documentos de `schemas/` sin `$schema` (catálogos, por ejemplo) no son JSON Schema y solo se leen.
            if rel.startswith("schemas/") and isinstance(doc, dict) and "$schema" in doc:
                counts["schema"] += 1
                if doc["$schema"] != SCHEMA_2020:
                    errors.append(f"{rel}: $schema distinto de JSON Schema 2020-12")
                elif jsonschema:
                    try:
                        jsonschema.Draft202012Validator.check_schema(doc)
                    except jsonschema.SchemaError as exc:
                        errors.append(f"{rel}: esquema inválido ({exc.message[:120]})")
        elif yaml:
            counts["yaml"] += 1
            try:
                yaml.safe_load(text)
            except yaml.YAMLError as exc:
                errors.append(f"{rel}: YAML inválido ({str(exc)[:120]})")

    mode = "con metaesquema" if jsonschema else "sin jsonschema (solo sintaxis)"
    print(f"contratos: {counts['json']} JSON ({counts['schema']} esquemas), {counts['yaml']} YAML; {mode}")
    for err in errors[:20]:
        print(f"  {err}")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
