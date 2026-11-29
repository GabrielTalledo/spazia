"""Despacho de mensajes entrantes del agente (D-07, R29): órdenes y *Shadow*, con rutas extensibles.

Punto de extensión de los lotes 06 (jobs `deploy_model`, `rollback_model`, `update_agent`) y 07 (vista instantánea):
registrar una ruta con `register_route(sufijo, manejador)` sin tocar el enrutador. Aquí se registran también los
diagnósticos de la sesión de mantenimiento (ADR-0025).
"""

from __future__ import annotations

import json
from collections.abc import Awaitable, Callable

from .maintenance import LogSource, default_log_source, maintenance_handlers
from .shadow import shadow_topic

Route = Callable[[str, bytes], Awaitable[None]]
# Respuestas de Jobs que atiende el despliegue firmado (SPEC-023); el *Shadow* se evalúa antes por tópico exacto.
JOB_ROUTE_SUFFIXES = ("/jobs/notify-next", "/jobs/start-next/accepted", "/get/accepted")


def topic_for(env: str, node_id: str, kind: str) -> str:
    """El node_id y el tipo viajan solo en el tópico (INV-06)."""
    return f"$aws/rules/tesis_spazia_{env}_ingest/v1/{node_id}/{kind}"


class DispatchMixin:
    """Enrutamiento de tópicos y acuses; usa los atributos que `Agent` fija en su constructor."""

    _routes: list[tuple[str, Route]]
    # Origen de `diag_tail_logs`; una asignación en la instancia lo reemplaza (FE-62).
    log_source: LogSource = staticmethod(default_log_source)

    def on_outbox_sent(self, listener: Callable[[str], None]) -> None:
        """Avisa `listener(topic)` tras cada envío de la cola con acuse del broker (diagnóstico de la cola)."""
        self._outbox.add_sent_listener(listener)

    def extra_handlers(self) -> dict:
        """Órdenes que se suman a las propias del agente: los diagnósticos de la sesión (FE-62, SPEC-030 §2.3)."""
        return maintenance_handlers(self)

    def register_route(self, suffix: str, handler: Route) -> None:
        """Agrega una ruta por sufijo de tópico; se evalúa después de las órdenes y el *Shadow*."""
        if not hasattr(self, "_routes"):
            self._routes = []
        self._routes.append((suffix, handler))

    def register_job_routes(self, handler: Route) -> None:
        """Rutas de `deploy_model`, `rollback_model` y `update_agent`; el manejador filtra por su propio *Thing*."""
        for suffix in JOB_ROUTE_SUFFIXES:
            self.register_route(suffix, handler)

    async def handle_message(self, topic: str, payload: bytes) -> None:
        """Enrutador para `Link(on_message=...)`: órdenes, `get/accepted` y `update/delta` del Shadow; solo de los
        temas del propio nodo (INV-06): una orden en el tema de otro nodo no se atiende."""
        if self._own_commands(topic):
            await self.handle_command(payload)
        elif topic == shadow_topic(self.node_id, "get/accepted"):
            await self.handle_shadow_get(json.loads(payload))
        elif topic == shadow_topic(self.node_id, "update/delta"):
            await self.handle_shadow_delta(json.loads(payload))
        else:
            for suffix, handler in getattr(self, "_routes", []):
                if topic.endswith(suffix):
                    await handler(topic, payload)
                    break

    def _own_commands(self, topic: str) -> bool:
        """`tesis-spazia/<entorno>/v1/<node_id>/commands` con el `node_id` de este nodo (INV-06)."""
        parts = topic.split("/")
        return len(parts) == 5 and parts[0] == "tesis-spazia" and parts[2:] == ["v1", self.node_id, "commands"]

    async def handle_command(self, raw: bytes) -> None:
        await self.commands.handle(raw)

    async def _ack_sink(self, body: dict) -> None:
        """Encola el acuse como prioritario y lo envía ya si hay ficha; nunca espera dentro del manejador."""
        if self.ctl.clock.is_synchronized():
            topic, now = topic_for(self.config.env, self.node_id, "ack"), self.ctl.clock.now()
            self._outbox.enqueue_urgent(topic, self._build("ack", body, "on_demand"), now)
        await self._outbox.drain()

    async def emit_urgent(self, kind: str, body: dict, reason: str) -> str | None:
        """Encola un mensaje persistente y prioritario, intenta enviarlo ya y devuelve su `msg_id` (None sin hora)."""
        if not self.ctl.clock.is_synchronized():
            return None
        message = self._build(kind, body, reason)
        self._outbox.enqueue_urgent(topic_for(self.config.env, self.node_id, kind), message, self.ctl.clock.now())
        await self._outbox.drain()
        return message["msg_id"]

    def is_pending(self, msg_id: str) -> bool:
        """Si el mensaje sigue en la cola persistente (sin acuse del broker)."""
        return any(payload.get("msg_id") == msg_id for _, _, payload in self.queue.pending(self.queue.depth() or 1))

    async def handle_shadow_get(self, doc: dict) -> None:
        await self.shadow.on_document(doc, partial=False)

    async def handle_shadow_delta(self, doc: dict) -> None:
        await self.shadow.on_document(doc, partial=True)
