"""Shadow `config` del nodo (R34, D-07, D-28): valida node-config/2, aplica, persiste de forma atómica y reporta.

El documento deseado se valida a mano (sin dependencias en el nodo) con las mismas reglas que el esquema abierto de
`contracts/schemas/node-config.v2`; un documento inválido no se aplica y su motivo va en `reported.config_error`.
"""

from __future__ import annotations

import asyncio
import copy
import json
import os
import re
from dataclasses import replace
from pathlib import Path

from . import __version__
from .config import NodeConfig
from .hal.base import is_available, variables_of

MAX_DOC_BYTES = 8192  # límite del Shadow (node-config/2)
STATE_FILE = "config.json"
_VAR = re.compile(r"^[a-z][a-z0-9_]{1,39}$")
_PAGE = re.compile(r"^[a-z][a-z0-9_]{0,23}$")
_ACTIVE = re.compile(r"^([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-4]):[0-5][0-9]$")
_MODEL = re.compile(r"^[a-z0-9_-]+@[0-9]+\.[0-9]+\.[0-9]+$")
# Campo entero → (mínimo, máximo) por bloque, tal como el esquema node-config/2.
_INT_RANGES = {
    "sampling": {"read_every_s": (1, 60)},
    "publishing": {"every_s": (30, 3600), "idle_every_s": (30, 3600), "heartbeat_every_s": (30, 3600)},
    "display": {"page_every_s": (2, 120)},
    "vision": {"every_s": (5, 3600), "zones_version": (1, None)},
}
_BOOLS = {"publishing": ("on_change",), "alarms": ("local_display", "local_sound"), "vision": ("enabled",)}


def shadow_topic(thing: str, suffix: str) -> str:
    return f"$aws/things/{thing}/shadow/name/config/{suffix}"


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
    for key in _BOOLS.get(name, ()):
        if key in block and not isinstance(block[key], bool):
            return f"{name}.{key} debe ser verdadero o falso"
    return None


def _check_rules(rules: object) -> str | None:
    if not isinstance(rules, list) or len(rules) > 16:
        return "alarms.offline_rules debe ser una lista de hasta 16 reglas"
    for rule in rules:
        if not isinstance(rule, dict) or len(rule) < 2 or not _VAR.match(str(rule.get("var", ""))):
            return "alarms.offline_rules tiene una regla sin variable o sin umbral"
        if any(k in rule and not _is_number(rule[k]) for k in ("gte", "lte")):
            return "alarms.offline_rules tiene un umbral no numérico"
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
    return _check_strings(doc)


def apply_desired(base: NodeConfig, desired: dict) -> NodeConfig:
    """Traduce node-config/2 a la configuración del agente; lo local (entorno, controladores, mount) se conserva."""
    sampling = desired.get("sampling", {})
    publishing = desired.get("publishing", {})
    schedule = desired.get("schedule", {})
    alarms = desired.get("alarms", {})
    vision = desired.get("vision", {})
    return replace(
        base,
        config_version=desired["version"],
        read_every_s=sampling.get("read_every_s", 10),
        publish_every_s=publishing.get("every_s", 60),
        idle_every_s=publishing.get("idle_every_s", 300),
        heartbeat_every_s=publishing.get("heartbeat_every_s", 300),
        on_change=publishing.get("on_change", True),
        active=schedule.get("active", "07:00-22:00"),
        tz=schedule.get("tz", "America/Lima"),
        offline_rules=list(alarms.get("offline_rules", [])),
        vision_every_s=vision.get("every_s", 60),
    )


def merge(target: dict, patch: dict) -> dict:
    """Mezcla profunda de un `delta` sobre el deseado vigente; un nulo borra la clave (semántica del Shadow)."""
    result = copy.deepcopy(target)
    for key, value in patch.items():
        if value is None:
            result.pop(key, None)
        elif isinstance(value, dict) and isinstance(result.get(key), dict):
            result[key] = merge(result[key], value)
        else:
            result[key] = copy.deepcopy(value)
    return result


class ShadowState:
    """Deseado aplicado, último error y archivo persistido en `state_dir` (temporal más renombrado atómico)."""

    def __init__(self, state_dir: Path | None) -> None:
        self.path = state_dir / STATE_FILE if state_dir is not None else None
        self.desired: dict | None = None
        self.error: str | None = None

    def load(self) -> dict | None:
        """Recupera el último deseado aplicado; un archivo ilegible se ignora (se espera el próximo `get`)."""
        if self.path is None or not self.path.exists():
            return None
        try:
            doc = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            return None
        if validate_node_config(doc) is None:
            self.desired = doc
        return self.desired

    def save(self, desired: dict) -> None:
        self.desired = desired
        if self.path is None:
            return
        tmp = self.path.with_suffix(".tmp")
        with tmp.open("w", encoding="utf-8") as handle:
            json.dump(desired, handle, ensure_ascii=False)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(tmp, self.path)

    def candidate(self, doc: dict, *, partial: bool) -> dict | None:
        """Deseado propuesto por `get/accepted` (completo) o por `delta` (parcial sobre el vigente)."""
        state = doc.get("state", {}) if isinstance(doc, dict) else {}
        body = state.get("desired") if not partial else state
        if not isinstance(body, dict):
            return None
        return merge(self.desired or {}, body) if partial else body


def reported_body(config: NodeConfig, capabilities: dict, error: str | None) -> dict:
    """Cuerpo `state.reported` según shadow-reported/1 (config_version, capabilities y mount)."""
    body = {
        "config_version": config.config_version,
        "agent_version": __version__,
        "config_error": error[:280] if error else None,
        "capabilities": capabilities,
    }
    if config.mount:
        body["mount"] = config.mount
    return body


class ShadowSync:
    """Lado del agente del Shadow `config`: aplica lo deseado, lo persiste y publica `reported` (R34, D-28).

    `agent` aporta `node_id`, `ctl`, `publisher`, `config` y `reconfigure(config)`; el reporte se publica al recibir
    el documento (`get/accepted` o `delta`), al arrancar y al reconectar (`sync`), y se reintenta si el enlace cayó.
    """

    def __init__(self, agent, state_dir: Path | None, bucket) -> None:
        self.agent = agent
        self.bucket = bucket  # el mismo cubo del envío: todo lo publicado cuenta para el pico de R27
        self.state = ShadowState(state_dir)
        self._lock = asyncio.Lock()
        self.starved = False
        self.due = ["get", "update"]  # al arrancar: pedir el documento y reportar lo aplicado

    def restore(self, config: NodeConfig) -> NodeConfig:
        """Configuración con el último deseado aplicado y persistido, si lo hay."""
        saved = self.state.load()
        return apply_desired(config, saved) if saved is not None else config

    async def on_document(self, doc: dict, *, partial: bool) -> None:
        """Valida y aplica; un documento inválido no se aplica y su motivo se reporta en `config_error`."""
        desired = self.state.candidate(doc, partial=partial)
        if desired is not None:
            self.state.error = validate_node_config(desired)
            if self.state.error is None and desired != self.state.desired:
                self.state.save(desired)
                self.agent.reconfigure(apply_desired(self.agent.config, desired))
        await self.report()

    def capabilities(self) -> dict:
        """Variables y módulos operativos según los controladores presentes (D-28)."""
        ctl = self.agent.ctl
        sensor_ok = is_available(ctl.sensor)
        modules = {"environment": sensor_ok, "display": is_available(ctl.display), "buzzer": is_available(ctl.buzzer)}
        modules["vision"] = is_available(ctl.counter)
        return {"variables": list(variables_of(ctl.sensor)) if sensor_ok else [], "modules": modules}

    async def report(self) -> bool:
        """Deja `reported` pendiente y lo publica ya si hay ficha; nunca espera (el manejador vuelve de inmediato)."""
        return await self._want("update")

    async def request(self) -> bool:
        """Pide el documento completo (`get`); la respuesta llega por `get/accepted`."""
        return await self._want("get")

    async def _want(self, step: str) -> bool:
        if step not in self.due:
            self.due.append(step)
        return await self.pump()

    async def pump(self) -> bool:
        """Publica lo pendiente mientras haya fichas del cubo compartido (pico de R27); False si cayó el enlace."""
        if self._lock.locked():  # otro envío en curso se encarga de lo pendiente
            return True
        async with self._lock:
            while self.due and self.bucket.try_take():
                step = self.due[0]
                if not await self.agent.publisher.publish(shadow_topic(self.agent.node_id, step), self._payload(step)):
                    self.starved = False  # enlace caído: no hay prisa hasta reconectar
                    return False
                if step in self.due:
                    self.due.remove(step)
            self.starved = bool(self.due)  # quedó algo por falta de ficha
            return True

    def _payload(self, step: str) -> dict:
        if step == "get":
            return {}
        return {"state": {"reported": reported_body(self.agent.config, self.capabilities(), self.state.error)}}

    async def sync(self, outbox) -> bool:
        """Paso del bucle del agente (R34): al arrancar y tras cada corte vuelve a pedir `get` y a reportar."""
        if outbox.link_lost or not getattr(self.agent.publisher, "connected", True):
            outbox.link_lost = False
            self.due = ["get", "update"]
        return await self.pump()
