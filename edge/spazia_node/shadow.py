"""Shadow `config` del nodo (R34, D-07, D-28): valida node-config/2, aplica, persiste de forma atómica y reporta.

El documento deseado se valida en `node_config.py` con las reglas de `contracts/schemas/node-config.v2`;
un documento inválido o no aplicable no se aplica ni se guarda, y su motivo va en `reported.config_error`.
"""

from __future__ import annotations

import asyncio
import copy
import json
import os
from collections.abc import Callable
from dataclasses import replace
from pathlib import Path

from . import __version__
from .aggregator import ThresholdWatcher, rules_from_config
from .clock_schedule import ActiveSchedule, known_tz
from .config import NodeConfig
from .hal.base import is_available, variables_of
from .modes import REPLACED_KEYS, apply_mode, mode_changed_detail, mode_key
from .node_config import validate_node_config
from .retry import Backoff, rejection_of

STATE_FILE = "config.json"


def shadow_topic(thing: str, suffix: str) -> str:
    return f"$aws/things/{thing}/shadow/name/config/{suffix}"


def apply_desired(base: NodeConfig, desired: dict) -> NodeConfig:
    """Traduce node-config/2 a la configuración del agente; lo local (entorno, controladores, mount) se conserva."""
    sampling = desired.get("sampling", {})
    publishing = desired.get("publishing", {})
    schedule = desired.get("schedule", {})
    alarms = desired.get("alarms", {})
    vision = desired.get("vision", {})
    config = replace(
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
        local_display=alarms.get("local_display", True),
        local_sound=alarms.get("local_sound", True),
        vision_every_s=vision.get("every_s", 60),
    )
    return apply_mode(config, desired)  # el perfil del modo manda sobre los intervalos del documento (SPEC-027)


def check_applicable(config: NodeConfig) -> None:
    """Ensaya reglas y horario como lo hará el agente; lanza si la configuración no se puede aplicar (p. ej. zona)."""
    if not known_tz(config.tz):  # el horario caería en silencio a UTC: se rechaza
        raise ValueError(f"zona horaria desconocida {config.tz}")
    ThresholdWatcher(rules_from_config(config.offline_rules))
    ActiveSchedule(config.active, config.tz)


def build_config(base: NodeConfig, desired: dict) -> tuple[NodeConfig | None, str | None]:
    """Configuración lista para aplicar o el motivo por el que no se puede (antes de persistir nada)."""
    try:
        config = apply_desired(base, desired)
        check_applicable(config)
    except Exception as exc:  # cualquier falla al construir deja la configuración vigente
        return None, f"configuración no aplicable: {type(exc).__name__}: {exc}"
    return config, None


def merge(target: dict, patch: dict, replaced: frozenset[str] = frozenset()) -> dict:
    """Mezcla profunda de un `delta` sobre el deseado vigente; un nulo borra la clave (semántica del Shadow).

    Las claves de `replaced` se sustituyen enteras: el delta no trae las subclaves borradas (p. ej. la captura en
    pausa de `mode_profile`) y una mezcla conservaría el valor anterior.
    """
    result = copy.deepcopy(target)
    for key, value in patch.items():
        if value is None:
            result.pop(key, None)
        elif key not in replaced and isinstance(value, dict) and isinstance(result.get(key), dict):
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
        """Recupera el último deseado aplicado; un archivo ilegible o inválido deja `error` y se espera el `get`."""
        if self.path is None or not self.path.exists():
            return None
        try:
            doc = json.loads(self.path.read_text(encoding="utf-8"))
        except (OSError, ValueError) as exc:
            self.error = f"configuración guardada ilegible: {type(exc).__name__}"
            return None
        self.error = validate_node_config(doc)
        if self.error is None:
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
        return merge(self.desired or {}, body, REPLACED_KEYS) if partial else body


def reported_body(config: NodeConfig, capabilities: dict, error: str | None) -> dict:
    """Cuerpo `state.reported` según shadow-reported/1 (config_version, capabilities y mount)."""
    body = {
        "config_version": config.config_version,
        "agent_version": __version__,
        "config_error": error[:280] if error else None,
        "capabilities": capabilities,
        "mode": config.mode,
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
        self.boot_events: list[tuple[str, dict]] = []  # avisos del arranque que el agente emite con hora válida
        self.extras: Callable[[], dict] = dict  # campos de `reported` que aportan otros módulos (captura, SPEC-024)
        self._extras_sent: dict | None = None  # los del último `reported` publicado
        self._extras_built: dict = {}
        self.followers: list = []  # otros *Shadows* con nombre (p. ej. `zones`): `relink()` y `pump()` (ADR-0024)
        self.retry = Backoff(agent.ctl.clock)  # PUBACK de rechazo: se espera sin frenar latido ni telemetría

    def restore(self, config: NodeConfig) -> NodeConfig:
        """Último deseado aplicado y persistido; si no sirve, la base y un evento `deploy_failed` al arrancar."""
        saved = self.state.load()
        applied, error = build_config(config, saved) if saved is not None else (None, None)
        if error is not None:
            self.state.desired, self.state.error = None, error
        if self.state.error is not None:
            self.boot_events.append(("deploy_failed", {"stage": "restore_config", "error": self.state.error[:200]}))
        return applied or config

    async def on_document(self, doc: dict, *, partial: bool) -> None:
        """Valida y aplica; un documento inválido no se aplica y su motivo se reporta en `config_error`."""
        prior, prior_error = self.state.desired, self.state.error
        desired = self.state.candidate(doc, partial=partial)
        if desired is not None:
            self.state.error = validate_node_config(desired)
            if self.state.error is None and desired != self.state.desired:
                config, self.state.error = build_config(self.agent.config, desired)
                if config is not None:  # se persiste solo lo que se pudo construir (R34)
                    self.state.save(desired)
                    self._apply(config)
        if partial and desired is not None and desired == prior and self.state.error == prior_error:
            return  # delta ya aplicada: reportarla de nuevo la reenvía sin fin
        await self.report()

    def _apply(self, config: NodeConfig) -> None:
        """Reconfigura el agente y avisa `mode_changed` si cambió el modo o la versión de su perfil (SPEC-027 R15)."""
        before = mode_key(self.agent.config)
        self.agent.reconfigure(config)
        if mode_key(config) != before:
            self.agent.emit_event("mode_changed", mode_changed_detail(config))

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
            while self.due and self.retry.ready() and self.bucket.try_take():
                step = self.due[0]
                topic = shadow_topic(self.agent.node_id, step)
                if not await self.agent.publisher.publish(topic, self._payload(step)):
                    self.starved = False  # sin prisa: se espera la reconexión o la ventana de reintento
                    if (code := rejection_of(self.agent.publisher)) is None:
                        return False  # enlace caído
                    self.retry.reject(topic, code)
                    return True  # el broker respondió: el enlace sigue y la cola de datos se vacía igual
                self.retry.reset()
                if step == "update":
                    self._extras_sent = self._extras_built
                if step in self.due:
                    self.due.remove(step)
            self.starved = bool(self.due)  # quedó algo por falta de ficha
            return True

    def _payload(self, step: str) -> dict:
        if step == "get":
            return {}
        self._extras_built = self.extras()
        body = reported_body(self.agent.config, self.capabilities(), self.state.error)
        return {"state": {"reported": body | self._extras_built}}

    @property
    def waiting(self) -> bool:
        """Queda algo del `config` sin ficha o de un *Shadow* seguidor por publicar: el agente acorta su espera."""
        return self.starved or any(getattr(f, "pending", False) for f in self.followers)

    async def sync(self, outbox) -> bool:
        """Paso del bucle del agente (R34): al arrancar y tras cada corte vuelve a pedir `get` y a reportar; también
        reporta cuando cambia un campo aportado por otro módulo (p. ej. `vision_operational`)."""
        relinked = outbox.link_lost or not getattr(self.agent.publisher, "connected", True)
        if relinked:
            outbox.link_lost = False
            self.due = ["get", "update"]
            self.retry.reset()
        elif self._extras_sent not in (None, self.extras()) and "update" not in self.due:
            self.due.append("update")
        ok = await self.pump()
        for follower in self.followers:
            if relinked:
                follower.relink()
            ok = ok and await follower.pump()
        return ok
