"""Une la vista instantánea y la validación con el agente (D-06, D-07): los mismos manejadores en el nodo real y el
emulado; solo cambia la `FrameSource` (real o simulada).

Uso en el servicio o el emulador, antes de conectar: `attach(agent, link, source)`. Sustituye los manejadores
`capture_snapshot`, `capture_config_image` y `run_validation_capture` del `CommandRunner` (que sin cámara responden
`unsupported`) y da a cada manejador el `command_id` de la orden en curso, que fija el tópico de la respuesta.
También agrega a `state.reported` los campos `vision_operational` y `agent_params_schema_ref`, atiende el *Shadow*
`zones` (ADR-0024 P1) y hace que el conteo operativo salga por zona con su confianza.
"""

from __future__ import annotations

import asyncio
import contextvars
import json
from dataclasses import dataclass

from ..hal.base import is_available
from ..vision.frames import FrameSource
from ..vision.params_schema import schema_ref
from ..vision.zone_set import ZoneStore
from ..vision.zones_shadow import ZonesShadow, subscriptions
from .snapshot import ReplySink, SnapshotService
from .validation import PartSink, ValidationService
from .zoned_count import zoned_counts

PUBLISH_TIMEOUT_S = 10.0
_COMMAND_ID: contextvars.ContextVar[str | None] = contextvars.ContextVar("spazia_command_id", default=None)


def link_reply_sink(link) -> ReplySink:
    """Publica bytes crudos con la QoS pedida por el transporte del enlace; nunca lanza (False sin enlace)."""

    async def reply(topic: str, payload: bytes, qos: int) -> bool:
        if not getattr(link, "connected", False):
            return False
        try:
            await asyncio.wait_for(link.transport.publish(topic, payload, qos), PUBLISH_TIMEOUT_S)
        except Exception:
            return False
        return True

    return reply


def _command_id(raw: bytes) -> str | None:
    try:
        cmd = json.loads(raw)
    except (ValueError, UnicodeDecodeError):
        return None
    return str(cmd.get("command_id")) if isinstance(cmd, dict) else None


def vision_block(agent) -> object:
    """Bloque `vision` del node-config/2 vigente del Shadow (`{}` si aún no llegó)."""
    desired = getattr(getattr(agent.shadow, "state", None), "desired", None) or {}
    return desired.get("vision", {})


def part_sink(agent) -> PartSink:
    """Encola cada parte de la validación en la cola local (kind `validation`, INV-01) y la envía al ritmo del cubo."""

    async def emit(body: dict) -> None:
        agent._emit("validation", body, "on_demand")
        await agent.pump()

    return emit


@dataclass
class Capture:
    snapshot: SnapshotService
    validation: ValidationService
    zones: ZonesShadow

    def operational(self) -> bool:
        """Valor de `vision_operational` para el estado reportado (shadow-reported v1, R5)."""
        return self.snapshot.operational()

    def reported(self) -> dict:
        """Campos de `state.reported` que aporta la visión; el esquema completo viaja en el paquete, aquí su huella."""
        return {"vision_operational": self.operational(), "agent_params_schema_ref": schema_ref()}


def _attach_zones(agent) -> ZonesShadow:
    """Shadow `zones` como seguidor del `config` y sus rutas antes que las de Jobs (que también terminan en
    `/get/accepted`)."""
    path = agent.shadow.state.path
    zones = ZonesShadow(agent.node_id, ZoneStore(path.parent if path is not None else None), agent.publisher,
                        agent.shadow.bucket, agent.ctl.clock)  # fmt: skip
    agent.shadow.followers.append(zones)
    for topic in subscriptions(agent.node_id):
        agent.register_route(topic, zones.on_message)
    agent._routes.sort(key=lambda route: "/shadow/name/zones/" not in route[0])
    return zones


def _bind_handlers(runner, snapshot: SnapshotService, validation: ValidationService) -> None:
    def bound(run):
        async def handler(params: dict) -> str | None:
            return await run(_COMMAND_ID.get(), params)

        return handler

    runner.handlers["capture_snapshot"] = bound(snapshot.run)
    runner.handlers["capture_config_image"] = bound(snapshot.run)
    runner.handlers["run_validation_capture"] = bound(validation.run)
    original = runner.handle

    async def handle(raw: bytes) -> None:
        token = _COMMAND_ID.set(_command_id(raw))
        try:
            await original(raw)
        finally:
            _COMMAND_ID.reset(token)

    runner.handle = handle


def attach(agent, link, source: FrameSource, reply: ReplySink | None = None, emit: PartSink | None = None) -> Capture:
    """Registra los manejadores de captura, el Shadow `zones` y el conteo por zona; devuelve los servicios."""
    env, node_id = agent.config.env, agent.node_id
    zones = _attach_zones(agent)
    snapshot = SnapshotService(
        env, node_id, source, lambda: vision_block(agent), lambda: is_available(agent.ctl.counter),
        reply or link_reply_sink(link),
    )  # fmt: skip
    validation = ValidationService(
        env, node_id, agent.ctl.clock, source, lambda: vision_block(agent), zones.for_version, emit or part_sink(agent)
    )
    _bind_handlers(agent.commands, snapshot, validation)
    agent.zoned_counts = zoned_counts(source, lambda: vision_block(agent), zones.for_version)
    capture = Capture(snapshot, validation, zones)
    agent.shadow.extras = capture.reported
    return capture
