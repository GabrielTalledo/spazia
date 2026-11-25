"""Revisión estática de las API de contrato: OpenAPI 3.1 (errores RFC 9457 400/403/404, roles, módulos, herramientas
T-01..T-21 con entrada y salida, flujos SSE, rutas en kebab-case) y AsyncAPI 3 (canales y cargas que apuntan a esquemas
existentes). Sin datos anónimos (INV-05), API pública de solo lectura (R10), salidas de herramientas con nulos (INV-03),
webhook firmado (RF-22) y cambios no aditivos entre versiones de esquemas y del OpenAPI (RNF-22). SPEC-002 R7, R9–R13.
"""
from __future__ import annotations

import json
import pathlib
import re

import yaml
from jsonschema import Draft202012Validator
from referencing import Registry

MODULES = {"space", "devices", "telemetry", "occupancy", "alerting", "recommendation", "booking", "notification",
           "reporting", "scheduling", "assistant", "operations", "integration", "identity", "audit"}
ROLES = {"public", "user", "operator", "admin", "service", "api_client"}
REQUIRED_ERRORS = ("400", "403", "404")
METHODS = ("get", "post", "put", "patch", "delete")
SEGMENT = re.compile(r"^([a-z0-9]+(-[a-z0-9]+)*|\{[a-z_]+\})$")
KINDS = ("readings", "occupancy", "heartbeat", "event", "ack")
# Únicas operaciones sin sesión: el ingreso OIDC (03 D-09) y la salud, que no devuelven datos (INV-05).
ANONYMOUS_ALLOWED = {("get", "/auth/login"), ("get", "/auth/callback"), ("get", "/api/v1/health")}


def _resolve(spec: dict, node: dict) -> dict:
    """Sigue un $ref local (#/components/...) para leer respuestas compartidas."""
    while isinstance(node, dict) and "$ref" in node and node["$ref"].startswith("#/"):
        target = spec
        for part in node["$ref"][2:].split("/"):
            target = target[part]
        node = target
    return node


def _anonymous(op: dict, spec: dict) -> bool:
    security = op.get("security", spec.get("security", []))
    return "public" in op.get("x-roles", []) or not security or {} in security


def check_openapi(path: pathlib.Path, prefixes: tuple[str, ...]) -> tuple[int, list[str]]:
    spec = yaml.safe_load(path.read_text(encoding="utf-8"))
    rel, errors, ops, seen = path.name, [], 0, set()
    if not str(spec.get("openapi", "")).startswith("3.1"):
        errors.append(f"{rel}: no es OpenAPI 3.1")
    for name, schema in spec.get("components", {}).get("schemas", {}).items():
        try:
            Draft202012Validator.check_schema(schema)
        except Exception as exc:  # el metaesquema informa el detalle
            errors.append(f"{rel}: esquema {name} inválido ({str(exc)[:80]})")
    for route, item in spec.get("paths", {}).items():
        prefix = next((p for p in prefixes if route.startswith(p)), None)
        if prefix is None:
            errors.append(f"{rel}: {route} fuera de {prefixes}")
            prefix = ""
        for seg in route[len(prefix):].strip("/").split("/"):
            if seg and not SEGMENT.match(seg):
                errors.append(f"{rel}: segmento «{seg}» de {route} no es kebab-case")
        for method in METHODS:
            op = item.get(method)
            if op is None:
                continue
            ops += 1
            where = f"{rel}: {method.upper()} {route}"
            op_id = op.get("operationId")
            if not op_id or op_id in seen:
                errors.append(f"{where}: operationId ausente o repetido")
            seen.add(op_id)
            if not set(op.get("tags", [])) & MODULES:
                errors.append(f"{where}: sin etiqueta de módulo")
            roles = op.get("x-roles")
            if not roles or not set(roles) <= ROLES:
                errors.append(f"{where}: x-roles ausente o desconocido")
            responses = op.get("responses", {})
            if prefix == "/api/public/v1/":
                errors += _public_rules(spec, method, op, where)
            elif _anonymous(op, spec):
                if (method, route) not in ANONYMOUS_ALLOWED:
                    errors.append(f"{where}: admite acceso sin sesión (INV-05, 03 D-09)")
            elif "401" not in responses:
                errors.append(f"{where}: falta respuesta 401 en una ruta con sesión")
            for code in REQUIRED_ERRORS:
                body = _resolve(spec, responses.get(code, {})) if code in responses else None
                if body is None:
                    errors.append(f"{where}: falta respuesta {code}")
                elif "application/problem+json" not in body.get("content", {}):
                    errors.append(f"{where}: {code} sin application/problem+json (RFC 9457)")
    return ops, errors


def _public_rules(spec: dict, method: str, op: dict, where: str) -> list[str]:
    """R10: la API pública es de solo lectura, con clave de cliente, rol api_client y cuota (429)."""
    errors = []
    schemes = spec.get("components", {}).get("securitySchemes", {})
    api_keys = {n for n, s in schemes.items() if s.get("type") == "apiKey"}
    security = op.get("security", spec.get("security", []))
    if method != "get":
        errors.append(f"{where}: la API pública solo admite GET")
    if not security or any(not (set(req) & api_keys) for req in security):
        errors.append(f"{where}: sin clave de cliente obligatoria")
    if op.get("x-roles") != ["api_client"]:
        errors.append(f"{where}: rol distinto de api_client")
    if "429" not in op.get("responses", {}):
        errors.append(f"{where}: falta respuesta 429 (cuota)")
    return errors


def _non_nullable_numbers(spec: dict, node, where: str, seen: set) -> list[str]:
    """Rutas a números que no admiten null (INV-03), siguiendo $ref locales una sola vez."""
    found = []
    if isinstance(node, dict):
        ref = node.get("$ref", "")
        if ref.startswith("#/components/schemas/"):
            if ref in seen:
                return found
            seen.add(ref)
            return _non_nullable_numbers(spec, _resolve(spec, node), f"{where}->{ref.rsplit('/', 1)[1]}", seen)
        kind = node.get("type")
        kinds = kind if isinstance(kind, list) else [kind]
        if "number" in kinds and "null" not in kinds and "const" not in node and not node.get("x-never-missing"):
            found.append(where)
        for name, sub in node.get("properties", {}).items():
            found += _non_nullable_numbers(spec, sub, f"{where}.{name}", seen)
        if "items" in node:
            found += _non_nullable_numbers(spec, node["items"], f"{where}[]", seen)
        for key in ("allOf",):
            for sub in node.get(key, []):
                found += _non_nullable_numbers(spec, sub, where, seen)
    return found


def check_tool_nulls(path: pathlib.Path) -> list[str]:
    """Las salidas de T-01..T-21 nunca fuerzan un número: un estadístico sin datos es null, no 0 (INV-03)."""
    spec = yaml.safe_load(path.read_text(encoding="utf-8"))
    errors = []
    for name, schema in spec.get("components", {}).get("schemas", {}).items():
        if name.startswith("ToolOut"):
            errors += [f"{path.name}: {w} es numérico sin null (INV-03)" for w in _non_nullable_numbers(spec, schema, name, set())]
    return errors


# Acciones sensibles con TOTP vigente: 03 D-09 (usuarios y roles, clientes de API, topes de IA) y SPEC-003 R11 (dominios,
# webhooks y despliegue de flota, [SUPUESTO]).
SENSITIVE_OPERATIONS = {"createUser", "updateUser", "setSpaceAssignments", "createApiClient", "revokeApiClient",
                        "setAssistantSettings", "addAllowedDomain", "removeAllowedDomain", "createWebhook", "updateWebhook",
                        "createAgentDeployment"}


def check_sensitive(path: pathlib.Path) -> list[str]:
    """Cada acción sensible se marca, responde 403 TotpRequired y es solo de admin; la cookie de sesión usa __Host- (D-09)."""
    spec = yaml.safe_load(path.read_text(encoding="utf-8"))
    errors, seen = [], set()
    for item in spec.get("paths", {}).values():
        for method in METHODS:
            op = item.get(method) or {}
            op_id = op.get("operationId")
            if op_id not in SENSITIVE_OPERATIONS and not op.get("x-sensitive"):
                continue
            seen.add(op_id)
            if op_id not in SENSITIVE_OPERATIONS:
                errors.append(f"{path.name}: {op_id} marcada sensible fuera de la lista")
                continue
            ok = (op.get("x-sensitive") is True and "Acción sensible: exige TOTP vigente" in op.get("description", "")
                  and op.get("responses", {}).get("403", {}).get("$ref") == "#/components/responses/TotpRequired"
                  and op.get("x-roles") == ["admin"])
            if not ok:
                errors.append(f"{path.name}: {op_id} sin marca de acción sensible, 403 TotpRequired o rol admin")
    errors += [f"{path.name}: falta la acción sensible {o}" for o in sorted(SENSITIVE_OPERATIONS - seen)]
    cookie = spec.get("components", {}).get("securitySchemes", {}).get("session", {}).get("name", "")
    callback = yaml.safe_dump(spec.get("paths", {}).get("/auth/callback", {}), allow_unicode=True)
    if not cookie.startswith("__Host-") or cookie not in callback:
        errors.append(f"{path.name}: la cookie de sesión debe llevar __Host- y coincidir con la de /auth/callback")
    return errors


def check_webhooks(path: pathlib.Path) -> list[str]:
    """RF-22: el webhook hacia terceros es CloudEvents 1.0 con firma HMAC en cabecera."""
    spec = yaml.safe_load(path.read_text(encoding="utf-8"))
    hooks = spec.get("webhooks", {})
    if not hooks:
        return [f"{path.name}: falta el contrato del webhook firmado (RF-22)"]
    errors = []
    for name, item in hooks.items():
        op = item.get("post", {})
        headers = {p.get("name") for p in op.get("parameters", []) if p.get("in") == "header"}
        if "webhook-signature" not in headers:
            errors.append(f"{path.name}: webhook {name} sin cabecera de firma")
        if "application/cloudevents+json" not in op.get("requestBody", {}).get("content", {}):
            errors.append(f"{path.name}: webhook {name} no es CloudEvents")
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


def check_tools(path: pathlib.Path) -> list[str]:
    """Cada herramienta T-01..T-21 (02 §7.1) tiene esquema de entrada con x-tool-id y roles, y su salida en x-tool-output."""
    spec = yaml.safe_load(path.read_text(encoding="utf-8"))
    schemas = spec.get("components", {}).get("schemas", {})
    inputs = {s.get("x-tool-id"): s for s in schemas.values() if isinstance(s, dict) and "x-tool-name" in s}
    errors = []
    for tool in (f"T-{n:02d}" for n in range(1, 22)):
        schema = inputs.get(tool)
        if schema is None:
            errors.append(f"{path.name}: falta la entrada de {tool}")
            continue
        out = schema.get("x-tool-output", "")
        if not out.startswith("#/components/schemas/") or out.rsplit("/", 1)[1] not in schemas:
            errors.append(f"{path.name}: {tool} sin esquema de salida (x-tool-output)")
    return errors


SSE_OPERATIONS = {"sendAssistantMessage", "openStream"}


def check_sse(path: pathlib.Path) -> list[str]:
    """El chat responde por SSE y /api/v1/stream es SSE, ambos con eventos declarados y sin caché (SD-03, D-08)."""
    spec = yaml.safe_load(path.read_text(encoding="utf-8"))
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
    return [f"{path.name}: flujo SSE incompleto en {missing}"] if missing else []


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


def check_apis(contracts: pathlib.Path, registry: Registry) -> tuple[str, list[str]]:
    errors, ops = [], 0
    main_api = contracts / "openapi" / "spazia-api.openapi.yaml"
    public_api = contracts / "openapi" / "public-api.openapi.yaml"
    for path, prefix in ((main_api, ("/api/v1/", "/auth/")), (public_api, ("/api/public/v1/",))):
        if not path.is_file():
            errors.append(f"openapi/{path.name}: no existe")
            continue
        count, found = check_openapi(path, prefix)
        ops += count
        errors += found
    if main_api.is_file():
        errors += check_tools(main_api) + check_sse(main_api) + check_tool_nulls(main_api) + check_webhooks(main_api) + check_sensitive(main_api)
    asyncapi = contracts / "asyncapi" / "node-messaging.asyncapi.yaml"
    errors += check_asyncapi(asyncapi, registry) if asyncapi.is_file() else ["asyncapi: no existe"]
    return f"operaciones HTTP: {ops}", errors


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
