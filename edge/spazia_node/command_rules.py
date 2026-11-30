"""Reglas de admisión de una orden (command.v1, R32, D-07, SPEC-030 §2.3 y R10, ADR-0025): forma y sesión.

Funciones puras sin estado: `check_command` dice por qué una orden está mal formada y `session_problem` por qué la
sesión de mantenimiento no la autoriza. El ciclo de vida y los acuses están en `commands.py`.
"""

from __future__ import annotations

import re
from datetime import datetime, timedelta

# Parámetros obligatorios por tipo (contracts/schemas/command.v1); los tipos sin entrada no llevan parámetros.
REQUIRED_PARAMS = {
    "display_message": ("text", "severity", "ttl_s"),
    "play_sound": ("pattern", "repetitions"),
    "capture_snapshot": ("max_width_px",),
    "capture_config_image": ("max_width_px",),
    "run_validation_capture": (),
    "restart_service": ("service",),
    "update_config": ("version",),
    "clear_display": (),
    "sync_time": (),
    "flush_queue": (),
    "set_mode": ("mode",),
    # Diagnósticos de la sesión (SPEC-030 §2.3): además de estos, los dos campos de la sesión y nada más.
    "diag_system_status": (),
    "diag_service_status": ("service",),
    "diag_network": (),
    "diag_queue_status": (),
    "diag_tail_logs": ("service", "lines", "level"),
    "diag_sensor_read": ("variable",),
    "diag_clock": (),
}
DIAGNOSTICS = {name for name in REQUIRED_PARAMS if name.startswith("diag_")}
IN_SESSION = {"restart_service", "sync_time", "flush_queue"}  # de mantenimiento; en ellas la sesión es opcional
SESSION_KEYS = {"session_id", "session_expires_at"}
SESSION_TOLERANCE = timedelta(seconds=60)
DIAGNOSTIC_VALIDITY = timedelta(seconds=60)
DIAG_SERVICES = ("node", "agent", "time_sync", "broker_client")
_VARIABLE = re.compile(r"^[a-z][a-z0-9_]{1,39}$")
MODES = ("normal", "event", "maintenance")
_NO_PARAMS = {"clear_display", "sync_time", "flush_queue"}
# Tipo de aviso en pantalla (command.v1, CAMBIO-017); opcional: sin él, el estilo sale de la severidad.
DISPLAY_STYLES = ("announcement", "info", "caution", "warning", "alert")
STYLE_BY_SEVERITY = {"info": "info", "warning": "warning", "critical": "alert"}
UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")


def parse_ts(value: object) -> datetime | None:
    try:
        return datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    except ValueError:
        return None


def check_command(cmd: dict) -> str | None:
    """Motivo del rechazo de una orden mal formada, o None si cumple lo esencial de command.v1."""
    if cmd.get("v") != 1 or cmd.get("type") not in REQUIRED_PARAMS:
        return "versión o tipo de orden desconocidos"
    attempt, params = cmd.get("attempt"), cmd.get("params")
    if not isinstance(attempt, int) or isinstance(attempt, bool) or not 1 <= attempt <= 4:
        return "attempt fuera de rango"
    if not isinstance(params, dict):
        return "params debe ser un objeto"
    stamps = (parse_ts(cmd.get("issued_at")), parse_ts(cmd.get("expires_at")))
    if any(ts is None or ts.tzinfo is None for ts in stamps):  # sin zona no se puede comparar con la hora UTC
        return "issued_at o expires_at no son fechas válidas con zona horaria"
    missing = [name for name in REQUIRED_PARAMS[cmd["type"]] if name not in params]
    allowed = SESSION_KEYS if cmd["type"] in IN_SESSION else set()
    if missing or (cmd["type"] in _NO_PARAMS and set(params) - allowed):
        return f"parámetros inválidos para {cmd['type']}"
    if cmd["type"] in DIAGNOSTICS:
        if not _diagnostic_params_ok(cmd["type"], params):
            return f"parámetros inválidos para {cmd['type']}"
        if stamps[1] - stamps[0] > DIAGNOSTIC_VALIDITY:  # vigencia de su clase (command-catalog.v1, DLT-016)
            return "la vigencia de un diagnóstico no puede pasar de 60 s"
    if cmd["type"] == "display_message" and "style" in params and params["style"] not in DISPLAY_STYLES:
        return "parámetros inválidos para display_message"
    if cmd["type"] == "set_mode" and (set(params) != {"mode"} or params["mode"] not in MODES):
        return "parámetros inválidos para set_mode"
    return None


def _diagnostic_params_ok(kind: str, params: dict) -> bool:
    """Lista cerrada: ni claves de más ni valores fuera de los enumerados (no hay texto libre ni argumentos)."""
    if set(params) - SESSION_KEYS != set(REQUIRED_PARAMS[kind]):
        return False
    if "service" in params and params["service"] not in DIAG_SERVICES:
        return False
    if kind == "diag_tail_logs":
        lines = params["lines"]
        return type(lines) is int and 1 <= lines <= 100 and params["level"] in ("warning", "error")
    if kind == "diag_sensor_read":
        return isinstance(params["variable"], str) and bool(_VARIABLE.match(params["variable"]))
    return True


def display_style(params: dict) -> str | None:
    """Estilo del aviso: el `style` explícito o, si un emisor viejo no lo envía, el que corresponde a la severidad."""
    return params.get("style") or STYLE_BY_SEVERITY.get(params.get("severity"))


def session_problem(cmd: dict, now: datetime) -> str | None:
    """Por qué la sesión no autoriza la orden, o None (R10): obligatoria en diagnósticos y, si viaja, vigente."""
    params = cmd["params"]
    if cmd["type"] not in DIAGNOSTICS and not (cmd["type"] in IN_SESSION and SESSION_KEYS & set(params)):
        return None
    expires = parse_ts(params.get("session_expires_at"))
    if not UUID.match(str(params.get("session_id", ""))) or expires is None or expires.tzinfo is None:
        return "La orden no trae una sesión de mantenimiento válida"
    return "La sesión de mantenimiento venció" if now - expires > SESSION_TOLERANCE else None
