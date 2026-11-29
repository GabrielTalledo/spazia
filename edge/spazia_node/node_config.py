"""Validación de node-config/2 (R34): las mismas reglas que el esquema abierto, sin dependencias en el nodo."""

from __future__ import annotations

import json
import re

MAX_DOC_BYTES = 8192  # límite del Shadow (node-config/2)
_VAR = re.compile(r"^[a-z][a-z0-9_]{1,39}$")
_PAGE = re.compile(r"^[a-z][a-z0-9_]{0,23}$")
_ACTIVE = re.compile(r"^([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-4]):[0-5][0-9]$")
_MODEL = re.compile(r"^[a-z0-9_-]+@[0-9]+\.[0-9]+\.[0-9]+$")
# Campo entero → (mínimo, máximo) por bloque, tal como el esquema node-config/2.
_INT_RANGES = {
    "sampling": {"read_every_s": (1, 60)},
    "publishing": {"every_s": (30, 3600), "idle_every_s": (30, 3600), "heartbeat_every_s": (30, 3600)},
    "display": {"page_every_s": (2, 120)},
    "vision": {
        "every_s": (5, 3600),
        "zones_version": (1, None),
        "min_box_px": (4, 200),
        "max_detections": (1, 300),
        "smoothing_window": (1, 10),
    },
}
# Campo numérico (entero o decimal) → (mínimo, máximo), tal como el bloque `vision` de node-config/2.
_NUM_RANGES = {"vision": {"min_confidence": (0.05, 0.95), "nms_iou": (0.1, 0.9), "light_min_lux_proxy": (0, 255)}}
_ENUMS = {"vision": {"input_size": (320, 416, 640)}}
_OBJECTS = {"vision": ("snapshot",)}
_BOOLS = {"publishing": ("on_change",), "alarms": ("local_display", "local_sound"), "vision": ("enabled",)}
_MODES = ("normal", "event", "maintenance")
_TEMPLATES = ("standard", "event", "maintenance")
# `mode_profile` (SPEC-027): campo entero → (mínimo, máximo); obligatorios salvo `capture_interval_s`.
_PROFILE_RANGES = {
    "version": (0, None),
    "reading_interval_s": (10, 3600),
    "heartbeat_interval_s": (30, 600),
    "capture_interval_s": (10, 3600),  # nulo o ausente: visión en pausa (el Shadow borra los nulos)
}


def _is_int(value: object) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def _is_number(value: object) -> bool:
    return isinstance(value, int | float) and not isinstance(value, bool)


def _check_block(name: str, block: object) -> str | None:
    if not isinstance(block, dict):
        return f"{name} debe ser un objeto"
    for key, (low, high) in _INT_RANGES.get(name, {}).items():
        if key in block:
            value = block[key]
            if not _is_int(value) or value < low or (high is not None and value > high):
                return f"{name}.{key} fuera de rango"
    for key, (low, high) in _NUM_RANGES.get(name, {}).items():
        if key in block and not (_is_number(block[key]) and low <= block[key] <= high):
            return f"{name}.{key} fuera de rango"
    for key, allowed in _ENUMS.get(name, {}).items():
        if key in block and not (_is_number(block[key]) and block[key] in allowed):
            return f"{name}.{key} no admitido"
    for key in _BOOLS.get(name, ()):
        if key in block and not isinstance(block[key], bool):
            return f"{name}.{key} debe ser verdadero o falso"
    if any(key in block and not isinstance(block[key], dict) for key in _OBJECTS.get(name, ())):
        return f"{name} tiene un bloque que debe ser un objeto"
    return None


def _check_rules(rules: object) -> str | None:
    if not isinstance(rules, list) or len(rules) > 16:
        return "alarms.offline_rules debe ser una lista de hasta 16 reglas"
    for rule in rules:
        if not isinstance(rule, dict) or len(rule) < 2 or not _VAR.match(str(rule.get("var", ""))):
            return "alarms.offline_rules tiene una regla sin variable o sin umbral"
        if any(k in rule and not _is_number(rule[k]) for k in ("gte", "lte", "deadband")):
            return "alarms.offline_rules tiene un umbral o una banda muerta no numéricos"
        if "deadband" in rule and rule["deadband"] < 0:
            return "alarms.offline_rules tiene una banda muerta negativa"
    return None


def _check_strings(doc: dict) -> str | None:
    variables = doc.get("variables", [])
    if not isinstance(variables, list) or len(variables) > 32 or len(set(map(str, variables))) != len(variables):
        return "variables debe ser una lista sin repetidos de hasta 32 códigos"
    if any(not isinstance(v, str) or not _VAR.match(v) for v in variables):
        return "variables tiene un código inválido"
    schedule = doc.get("schedule", {})
    if "active" in schedule and not (isinstance(schedule["active"], str) and _ACTIVE.match(schedule["active"])):
        return "schedule.active debe tener la forma HH:MM-HH:MM"
    if "tz" in schedule and not (isinstance(schedule["tz"], str) and 3 <= len(schedule["tz"]) <= 64):
        return "schedule.tz inválida"
    pages = doc.get("display", {}).get("pages", [])
    if not isinstance(pages, list) or len(pages) > 8 or len(set(map(str, pages))) != len(pages):
        return "display.pages debe ser una lista sin repetidos de hasta 8 páginas"
    if any(not isinstance(p, str) or not _PAGE.match(p) for p in pages):
        return "display.pages tiene un nombre inválido"
    model = doc.get("vision", {}).get("model")
    if model is not None and not (isinstance(model, str) and _MODEL.match(model)):
        return "vision.model inválido"
    return None


def _check_mode(doc: dict) -> str | None:
    """`mode` y `mode_profile` (SPEC-027); los aplica `modes.py`."""
    if "mode" in doc and doc["mode"] not in _MODES:
        return "mode debe ser normal, event o maintenance"
    if "mode_profile" not in doc:
        return None
    profile = doc["mode_profile"]
    if not isinstance(profile, dict):
        return "mode_profile debe ser un objeto"
    for key in ("version", "reading_interval_s", "heartbeat_interval_s", "display_template"):
        if key not in profile:
            return f"mode_profile.{key} es obligatorio"
    for key, (low, high) in _PROFILE_RANGES.items():
        value = profile.get(key)
        if value is None and key == "capture_interval_s":
            continue
        if not _is_int(value) or value < low or (high is not None and value > high):
            return f"mode_profile.{key} fuera de rango"
    if profile["display_template"] not in _TEMPLATES:
        return "mode_profile.display_template inválida"
    return None


def validate_node_config(doc: object) -> str | None:
    """Devuelve el motivo del rechazo en español o None si el documento cumple node-config/2."""
    if not isinstance(doc, dict):
        return "el documento deseado no es un objeto"
    size = len(json.dumps(doc, ensure_ascii=False, separators=(",", ":")).encode("utf-8"))
    if size > MAX_DOC_BYTES:
        return f"el documento ocupa {size} B y el límite es {MAX_DOC_BYTES} B"
    if doc.get("schema") != "node-config/2":
        return "schema debe ser node-config/2"
    if not _is_int(doc.get("version")) or doc["version"] < 1:
        return "version debe ser un entero mayor o igual a 1"
    for name in ("sampling", "publishing", "schedule", "alarms", "display", "vision"):
        if name in doc and (error := _check_block(name, doc[name])):
            return error
    if "offline_rules" in doc.get("alarms", {}) and (error := _check_rules(doc["alarms"]["offline_rules"])):
        return error
    return _check_mode(doc) or _check_strings(doc)
