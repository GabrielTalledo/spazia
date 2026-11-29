"""Revisión estática de las API de contrato: OpenAPI 3.1 (errores RFC 9457 400/403/404, roles, módulos, herramientas
T-01..T-21 con entrada y salida, flujos SSE, rutas en kebab-case) y AsyncAPI 3 (canales y cargas que apuntan a esquemas
existentes). Sin datos anónimos (INV-05), API pública de solo lectura (R10), salidas de herramientas con nulos (INV-03),
webhook firmado (RF-22) y cambios no aditivos entre versiones de esquemas y del OpenAPI (RNF-22). SPEC-002 R7, R9–R13.
"""
from __future__ import annotations

import pathlib
import re

import yaml
from jsonschema import Draft202012Validator
from referencing import Registry

from api_extra_checks import METHODS, check_asyncapi, check_sse, check_tools

MODULES = {"space", "devices", "telemetry", "occupancy", "alerting", "recommendation", "booking", "notification",
           "reporting", "scheduling", "assistant", "operations", "integration", "identity", "audit"}
ROLES = {"public", "user", "operator", "admin", "service", "api_client"}
REQUIRED_ERRORS = ("400", "403", "404")
# SPEC-025: los calendarios iCalendar (RFC 5545) se publican con la extensión .ics en el último segmento.
SEGMENT = re.compile(r"^([a-z0-9]+(-[a-z0-9]+)*(\.ics)?|\{[a-z_]+\})$")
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


def check_openapi(spec: dict, rel: str, prefixes: tuple[str, ...]) -> tuple[int, list[str]]:
    errors, ops, seen = [], 0, set()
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
    """R10: la API pública es de solo lectura, con clave de cliente, rol api_client y cuota (429).
    ADR-0029: los datos abiertos agregados (/open-data/) van sin clave, con rol public y cuota por IP."""
    errors = []
    schemes = spec.get("components", {}).get("securitySchemes", {})
    api_keys = {n for n, s in schemes.items() if s.get("type") == "apiKey"}
    security = op.get("security", spec.get("security", []))
    if method != "get":
        errors.append(f"{where}: la API pública solo admite GET")
    if " /api/public/v1/open-data/" in where:
        if security != [] or op.get("x-roles") != ["public"]:
            errors.append(f"{where}: datos abiertos sin security: [] y rol public (ADR-0029)")
        if "429" not in op.get("responses", {}):
            errors.append(f"{where}: falta respuesta 429 (cuota por IP)")
        return errors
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


def _mentions(node, text: str) -> bool:
    """Indica si algún texto dentro del nodo (claves o valores) contiene `text`."""
    if isinstance(node, dict):
        return any(_mentions(k, text) or _mentions(v, text) for k, v in node.items())
    if isinstance(node, list):
        return any(_mentions(v, text) for v in node)
    return isinstance(node, str) and text in node


def check_tool_nulls(spec: dict, name: str) -> list[str]:
    """Las salidas de T-01..T-21 nunca fuerzan un número: un estadístico sin datos es null, no 0 (INV-03)."""
    errors = []
    for schema_name, schema in spec.get("components", {}).get("schemas", {}).items():
        if schema_name.startswith("ToolOut"):
            errors += [f"{name}: {w} es numérico sin null (INV-03)" for w in _non_nullable_numbers(spec, schema, schema_name, set())]
    return errors


# Acciones sensibles con TOTP vigente: 03 D-09 (usuarios y roles, clientes de API, topes de IA), SPEC-003 R11 y DLT-028
# (dominios y correos permitidos, webhooks, cuarentena manual y despliegue de flota).
SENSITIVE_OPERATIONS = {"createUser", "updateUser", "setSpaceAssignments", "createApiClient", "revokeApiClient",
                        "setAssistantSettings", "addAllowedDomain", "removeAllowedDomain", "addAllowedEmail",
                        "removeAllowedEmail", "createWebhook", "updateWebhook", "createAgentDeployment", "deployModel",
                        "quarantineNode", "releaseNodeQuarantine", "deleteWebhook", "rotateWebhookSecret",
                        "approveModelVersion", "approveAgentRelease", "setFeatureSwitch",
                        # SPEC-027: baja, rotación de certificado y promoción de despliegue exigen TOTP.
                        "decommissionNode", "rotateNodeCertificate", "promoteAgentDeployment"}


def check_sensitive(spec: dict, name: str) -> list[str]:
    """Cada acción sensible se marca, responde 403 TotpRequired y es solo de admin; la cookie de sesión usa __Host- (D-09)."""
    errors, seen = [], set()
    for item in spec.get("paths", {}).values():
        for method in METHODS:
            op = item.get(method) or {}
            op_id = op.get("operationId")
            if op_id not in SENSITIVE_OPERATIONS and not op.get("x-sensitive"):
                continue
            seen.add(op_id)
            if op_id not in SENSITIVE_OPERATIONS:
                errors.append(f"{name}: {op_id} marcada sensible fuera de la lista")
                continue
            ok = (op.get("x-sensitive") is True and "Acción sensible: exige TOTP vigente" in op.get("description", "")
                  and op.get("responses", {}).get("403", {}).get("$ref") == "#/components/responses/TotpRequired"
                  and op.get("x-roles") == ["admin"])
            if not ok:
                errors.append(f"{name}: {op_id} sin marca de acción sensible, 403 TotpRequired o rol admin")
    errors += [f"{name}: falta la acción sensible {o}" for o in sorted(SENSITIVE_OPERATIONS - seen)]
    cookie = spec.get("components", {}).get("securitySchemes", {}).get("session", {}).get("name", "")
    if not cookie.startswith("__Host-") or not _mentions(spec.get("paths", {}).get("/auth/callback", {}), cookie):
        errors.append(f"{name}: la cookie de sesión debe llevar __Host- y coincidir con la de /auth/callback")
    return errors


def check_webhooks(spec: dict, name: str) -> list[str]:
    """RF-22: el webhook hacia terceros es CloudEvents 1.0 con firma HMAC en cabecera."""
    hooks = spec.get("webhooks", {})
    if not hooks:
        return [f"{name}: falta el contrato del webhook firmado (RF-22)"]
    errors = []
    for hook, item in hooks.items():
        op = item.get("post", {})
        headers = {p.get("name") for p in op.get("parameters", []) if p.get("in") == "header"}
        if "webhook-signature" not in headers:
            errors.append(f"{name}: webhook {hook} sin cabecera de firma")
        if "application/cloudevents+json" not in op.get("requestBody", {}).get("content", {}):
            errors.append(f"{name}: webhook {hook} no es CloudEvents")
    return errors


def check_stray_nulls(spec, name: str, where: str = "") -> list[str]:
    """Una clave nula dentro de un esquema delata texto YAML sin comillas que se partió en dos (p. ej. «a, b: c»)."""
    found = []
    if isinstance(spec, dict):
        is_schema = any(k in spec for k in ("type", "const", "$ref", "enum"))
        for key, value in spec.items():
            if is_schema and value is None and key not in ("default", "const", "example"):
                found.append(f"{name}: {where}/{key} es una clave suelta con valor nulo (¿comillas YAML?)")
            found += check_stray_nulls(value, name, f"{where}/{key}")
    elif isinstance(spec, list):
        for i, value in enumerate(spec):
            found += check_stray_nulls(value, name, f"{where}[{i}]")
    return found


def check_apis(contracts: pathlib.Path, registry: Registry) -> tuple[str, list[str]]:
    errors, ops = [], 0
    main_api = contracts / "openapi" / "spazia-api.openapi.yaml"
    public_api = contracts / "openapi" / "public-api.openapi.yaml"
    main_spec = None
    for path, prefix in ((main_api, ("/api/v1/", "/auth/")), (public_api, ("/api/public/v1/",))):
        if not path.is_file():
            errors.append(f"openapi/{path.name}: no existe")
            continue
        spec = yaml.safe_load(path.read_text(encoding="utf-8"))
        if path == main_api:
            main_spec = spec
        count, found = check_openapi(spec, path.name, prefix)
        ops += count
        errors += found
    if main_spec is not None:
        name = main_api.name
        errors += (check_tools(main_spec, name) + check_sse(main_spec, name) + check_tool_nulls(main_spec, name)
                   + check_webhooks(main_spec, name) + check_sensitive(main_spec, name))
    for path in sorted((contracts / "openapi").glob("*.yaml")):
        errors += check_stray_nulls(yaml.safe_load(path.read_text(encoding="utf-8")), path.name)
    asyncapi = contracts / "asyncapi" / "node-messaging.asyncapi.yaml"
    errors += check_asyncapi(asyncapi, registry) if asyncapi.is_file() else ["asyncapi: no existe"]
    return f"operaciones HTTP: {ops}", errors
