"""Revisiones complementarias de las API de contrato: herramientas T-01..T-21, flujos SSE, canales AsyncAPI y compatibilidad
aditiva (RNF-22) del OpenAPI y de los esquemas. Parte de `api_checks.py`, sin cambio de comportamiento. SPEC-002 R7, R9, R13.
"""
from __future__ import annotations

import json
import pathlib

import yaml
from jsonschema import Draft202012Validator
from referencing import Registry

METHODS = ("get", "post", "put", "patch", "delete")
KINDS = ("readings", "occupancy", "heartbeat", "event", "ack", "validation")


def check_tools(spec: dict, name: str) -> list[str]:
    """Cada herramienta T-01..T-21 (02 §7.1) tiene esquema de entrada con x-tool-id y roles, y su salida en x-tool-output."""
    schemas = spec.get("components", {}).get("schemas", {})
    inputs = {s.get("x-tool-id"): s for s in schemas.values() if isinstance(s, dict) and "x-tool-name" in s}
    errors = []
    for tool in (f"T-{n:02d}" for n in range(1, 22)):
        schema = inputs.get(tool)
        if schema is None:
            errors.append(f"{name}: falta la entrada de {tool}")
            continue
        out = schema.get("x-tool-output", "")
        if not out.startswith("#/components/schemas/") or out.rsplit("/", 1)[1] not in schemas:
            errors.append(f"{name}: {tool} sin esquema de salida (x-tool-output)")
    return errors


SSE_OPERATIONS = {"sendAssistantMessage", "openStream"}


def check_sse(spec: dict, name: str) -> list[str]:
    """El chat responde por SSE y /api/v1/stream es SSE, ambos con eventos declarados y sin caché (SD-03, D-08)."""
    found = set()
    for item in spec.get("paths", {}).values():
        for method in METHODS:
            op = item.get(method) or {}
            if op.get("operationId") in SSE_OPERATIONS:
                ok = op.get("responses", {}).get("200", {})
                media = ok.get("content", {}).get("text/event-stream", {})
                if media.get("x-sse-events") and "Cache-Control" in ok.get("headers", {}):
                    found.add(op["operationId"])
    missing = sorted(SSE_OPERATIONS - found)
    return [f"{name}: flujo SSE incompleto en {missing}"] if missing else []


def check_asyncapi(path: pathlib.Path, registry: Registry) -> list[str]:
    spec = yaml.safe_load(path.read_text(encoding="utf-8"))
    errors = []
    if not str(spec.get("asyncapi", "")).startswith("3."):
        errors.append(f"{path.name}: no es AsyncAPI 3")
    addresses = [c.get("address", "") for c in spec.get("channels", {}).values()]
    for kind in KINDS:
        if not any(a.endswith(f"/{kind}") and a.startswith("$aws/rules/") for a in addresses):
            errors.append(f"{path.name}: falta el canal de Basic Ingest para {kind}")
    for name, msg in spec.get("components", {}).get("messages", {}).items():
        payload = msg.get("payload", {})
        ref = payload.get("schema", {}).get("$ref") if isinstance(payload, dict) else None
        if ref is None:
            if msg.get("contentType") != "image/jpeg":
                errors.append(f"{path.name}: mensaje {name} sin carga con $ref")
            continue
        target = (path.parent / ref).resolve()
        if not target.is_file():
            errors.append(f"{path.name}: mensaje {name} apunta a {ref}, que no existe")
            continue
        schema = json.loads(target.read_text(encoding="utf-8"))
        validator = Draft202012Validator(schema, registry=registry)
        for example in msg.get("examples", []):
            if list(validator.iter_errors(example.get("payload"))):
                errors.append(f"{path.name}: ejemplo de {name} no valida contra {ref}")
    return errors


def api_breaking(old: dict, new: dict) -> list[str]:
    """RNF-22 en el OpenAPI: operación quitada, esquema de componente retirado o cambio no aditivo en él."""
    found = []
    for route, item in old.get("paths", {}).items():
        for method in METHODS:
            if method in item and method not in new.get("paths", {}).get(route, {}):
                found.append(f"{method.upper()} {route}: operación quitada")
    old_s, new_s = old.get("components", {}).get("schemas", {}), new.get("components", {}).get("schemas", {})
    for name, schema in old_s.items():
        if name not in new_s:
            found.append(f"esquema {name}: retirado")
        else:
            found += breaking_changes(schema, new_s[name], name)
    return found


def breaking_changes(old: dict, new: dict, where: str = "") -> list[str]:
    """Cambios no aditivos: propiedad quitada, requerido nuevo, valor de enum quitado o const distinto."""
    found = []
    if not isinstance(old, dict) or not isinstance(new, dict):
        return found
    old_props, new_props = old.get("properties", {}), new.get("properties", {})
    for name in old_props:
        if name not in new_props:
            found.append(f"{where}/{name}: propiedad quitada")
        else:
            found += breaking_changes(old_props[name], new_props[name], f"{where}/{name}")
    for name in set(new.get("required", [])) - set(old.get("required", [])):
        found.append(f"{where}: requerido nuevo «{name}»")
    if "enum" in old and "enum" in new and set(old["enum"]) - set(new["enum"]):
        found.append(f"{where}: valores de enum quitados {sorted(set(old['enum']) - set(new['enum']))}")
    if "const" in old and old.get("const") != new.get("const"):
        found.append(f"{where}: const cambiado")
    for name, sub in old.get("$defs", {}).items():
        found += breaking_changes(sub, new.get("$defs", {}).get(name, {}), f"{where}/$defs/{name}")
    return found
