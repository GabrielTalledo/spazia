"""Arnés de contratos v1: ejemplos válidos e inválidos contra sus esquemas (CP-01), reglas que JSON Schema no expresa
y compatibilidad aditiva frente a una línea base de Git (RNF-22). Las API (OpenAPI y AsyncAPI) las revisa `api_checks.py`.

Uso: python -X utf8 contracts/harness/run.py [--base REF]   (SPEC-002 R1–R14; salida 0 correcto, 1 hallazgos)
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import pathlib
import subprocess
import sys
from datetime import datetime

import yaml
from jsonschema import Draft202012Validator
from referencing import Registry, Resource

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import api_checks  # noqa: E402  (módulo hermano del arnés)
import api_extra_checks  # noqa: E402

ROOT = pathlib.Path(__file__).resolve().parents[2]
CONTRACTS = ROOT / "contracts"
SCHEMAS = CONTRACTS / "schemas"
EXAMPLES = CONTRACTS / "examples"
NODE_MESSAGES = {"readings", "occupancy", "heartbeat", "event", "ack"}
# Límites de tamaño en bytes del documento compacto en UTF-8 (03 D-07, D-27; límites de IoT Core).
SIZE_LIMITS = {"node-config": 8192, "shadow-config": 8192, "job-document": 32768, "command": 131072}
SIZE_LIMITS.update({kind: 131072 for kind in NODE_MESSAGES})
# ADR-0024: el Shadow zones guarda margen bajo 8 KB para los metadatos; validation viaja por Basic Ingest (128 KB).
SIZE_LIMITS.update({"zone-set": 7680, "validation": 131072})
# Caso de prueba común del hash del esquema de parámetros del agente (ADR-0024 P2): núcleo y nodo dan el mismo SHA-256.
PARAMS_FIXTURE = CONTRACTS / "harness" / "fixtures" / "agent-params-schema"


def load_schemas() -> tuple[dict[str, dict], Registry]:
    """Lee los esquemas por su $id y arma el registro que resuelve las referencias urn:spazia:schema:*."""
    by_id: dict[str, dict] = {}
    for path in sorted(SCHEMAS.glob("*.schema.json")):
        doc = json.loads(path.read_text(encoding="utf-8"))
        Draft202012Validator.check_schema(doc)
        by_id[doc["$id"]] = doc
    registry = Registry().with_resources((sid, Resource.from_contents(doc)) for sid, doc in by_id.items())
    return by_id, registry


def schema_for(kind: str, by_id: dict[str, dict]) -> dict | None:
    """El tipo de ejemplo es el nombre del esquema sin versión (carpeta de `examples/`)."""
    prefix = f"urn:spazia:schema:{kind}:"
    matches = [doc for sid, doc in by_id.items() if sid.startswith(prefix)]
    return max(matches, key=lambda d: int(d["$id"].rsplit(":", 1)[1])) if len(matches) else None


def parse_ts(value: str) -> datetime:
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def semantic_errors(kind: str, doc: dict, catalog: dict) -> list[str]:
    """Reglas del contrato que no caben en JSON Schema: tamaño máximo y vigencia de la orden según su clase."""
    errors = []
    size = len(json.dumps(doc, ensure_ascii=False, separators=(",", ":")).encode("utf-8"))
    limit = SIZE_LIMITS.get(kind)
    if limit and size > limit:
        errors.append(f"tamaño {size} B > {limit} B")
    if kind == "zone-set":
        errors += [f"zona {z.get('name')}: polygon_px con un número impar de coordenadas"
                   for z in doc.get("zones", []) if isinstance(z, dict) and len(z.get("polygon_px", [])) % 2]
    if kind == "validation" and isinstance(doc.get("part"), int) and isinstance(doc.get("parts"), int):
        if doc["part"] > doc["parts"]:
            errors.append(f"part {doc['part']} > parts {doc['parts']}")
    if kind == "command" and doc.get("type") in catalog["commands"]:
        cls = catalog["commands"][doc["type"]]["class"]
        validity = catalog["classes"][cls]["validity_s"]
        span = (parse_ts(doc["expires_at"]) - parse_ts(doc["issued_at"])).total_seconds()
        if not 0 < span <= validity:
            errors.append(f"vigencia {span:.0f} s fuera de (0, {validity}] de la clase {cls} (DLT-016)")
    return errors


def check_examples(by_id: dict, registry: Registry, catalog: dict) -> tuple[int, list[str]]:
    total, errors = 0, []
    for kind_dir in sorted(p for p in EXAMPLES.iterdir() if p.is_dir()):
        schema = schema_for(kind_dir.name, by_id)
        if schema is None:
            errors.append(f"examples/{kind_dir.name}: sin esquema")
            continue
        validator = Draft202012Validator(schema, registry=registry)
        for expect in ("valid", "invalid"):
            for path in sorted((kind_dir / expect).glob("*.json")):
                total += 1
                doc = json.loads(path.read_text(encoding="utf-8"))
                found = [e.message[:90] for e in validator.iter_errors(doc)] + semantic_errors(kind_dir.name, doc, catalog)
                rel = path.relative_to(CONTRACTS).as_posix()
                if expect == "valid" and found:
                    errors.append(f"{rel}: debía pasar y falla: {found[0]}")
                elif expect == "invalid" and not found:
                    errors.append(f"{rel}: debía fallar y pasa")
        if not list((kind_dir / "invalid").glob("*.json")):
            errors.append(f"examples/{kind_dir.name}: sin ejemplos inválidos")
    return total, errors


def check_catalog(by_id: dict, catalog: dict) -> list[str]:
    """El catálogo y los esquemas de orden y acuse dicen lo mismo (02 §8.3, DLT-016)."""
    errors = []
    types = set(by_id["urn:spazia:schema:command:1"]["properties"]["type"]["enum"])
    if types != set(catalog["commands"]):
        errors.append(f"catálogo y command.v1 difieren: {sorted(types ^ set(catalog['commands']))}")
    node_states = set(by_id["urn:spazia:schema:ack:1"]["properties"]["state"]["enum"])
    if not node_states <= set(catalog["states"]) or {"created", "sent"} & node_states:
        errors.append("estados del acuse incoherentes con el catálogo (el nodo no informa created ni sent)")
    for name, spec in catalog["commands"].items():
        if spec["class"] not in catalog["classes"]:
            errors.append(f"orden {name}: clase desconocida {spec['class']}")
    return errors


def check_params_fixture() -> list[str]:
    """El SHA-256 del JSON compacto con claves ordenadas (UTF-8) del esquema de ejemplo coincide con el fijado."""
    schema_path, hash_path = PARAMS_FIXTURE / "schema.json", PARAMS_FIXTURE / "sha256.txt"
    if not schema_path.is_file() or not hash_path.is_file():
        return ["harness/fixtures/agent-params-schema: falta schema.json o sha256.txt"]
    doc = json.loads(schema_path.read_text(encoding="utf-8"))
    body = json.dumps(doc, ensure_ascii=False, sort_keys=True, separators=(",", ":")).encode("utf-8")
    errors = [] if len(body) <= 8192 else [f"agent-params-schema: {len(body)} B > 8192 B"]
    if hashlib.sha256(body).hexdigest() != hash_path.read_text(encoding="utf-8").strip():
        errors.append("agent-params-schema: el SHA-256 canónico no coincide con sha256.txt")
    return errors


def git(*args: str) -> str | None:
    result = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, encoding="utf-8")
    return result.stdout if result.returncode == 0 else None


def check_compat(base: str, by_id: dict, registry: Registry) -> tuple[str, list[str]]:
    """Compatibilidad dentro de la versión mayor: los ejemplos válidos y los campos de la línea base siguen valiendo."""
    listing = git("ls-tree", "-r", "--name-only", base, "contracts/")
    if listing is None:
        return f"sin línea base ({base} no disponible)", []
    errors, checked = [], 0
    for rel in listing.splitlines():
        old_text = git("show", f"{base}:{rel}")
        if old_text is None:
            continue
        if rel.startswith("contracts/schemas/") and rel.endswith(".schema.json"):
            old = json.loads(old_text)
            new = by_id.get(old.get("$id"))
            if new is None:
                errors.append(f"{rel}: esquema {old.get('$id')} retirado sin versión mayor nueva")
                continue
            errors += [f"{rel}: {msg}" for msg in api_extra_checks.breaking_changes(old, new)]
            checked += 1
        elif rel.startswith("contracts/openapi/") and rel.endswith(".yaml"):
            current = ROOT / rel
            if not current.is_file():
                errors.append(f"{rel}: contrato OpenAPI retirado sin versión mayor nueva")
                continue
            new_api = yaml.safe_load(current.read_text(encoding="utf-8"))
            errors += [f"{rel}: {msg}" for msg in api_extra_checks.api_breaking(yaml.safe_load(old_text), new_api)]
            checked += 1
        elif "/valid/" in rel and rel.startswith("contracts/examples/"):
            kind = rel.split("/")[2]
            schema = schema_for(kind, by_id)
            if schema and list(Draft202012Validator(schema, registry=registry).iter_errors(json.loads(old_text))):
                errors.append(f"{rel}: ejemplo válido de la línea base ya no valida")
            checked += 1
    return f"{checked} artefactos de {base}", errors


def default_base() -> str:
    env = os.environ.get("CONTRACTS_BASE")
    if env:
        return env
    return "origin/main" if git("rev-parse", "--verify", "-q", "origin/main") else "main"


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Arnés de contratos (CP-01, RNF-22)")
    parser.add_argument("--base", default=None, help="referencia de Git con la línea base (por defecto origin/main)")
    args = parser.parse_args(argv)
    by_id, registry = load_schemas()
    catalog = json.loads((SCHEMAS / "command-catalog.v1.json").read_text(encoding="utf-8"))
    total, errors = check_examples(by_id, registry, catalog)
    errors += check_catalog(by_id, catalog) + check_params_fixture()
    api_summary, api_errors = api_checks.check_apis(CONTRACTS, registry)
    compat_summary, compat_errors = check_compat(args.base or default_base(), by_id, registry)
    errors += api_errors + compat_errors
    print(f"esquemas: {len(by_id)} · ejemplos: {total} · {api_summary} · compatibilidad: {compat_summary}")
    for err in errors[:40]:
        print(f"  FALLA {err}")
    print("resultado:", "con hallazgos" if errors else "correcto", f"({len(errors)})")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
