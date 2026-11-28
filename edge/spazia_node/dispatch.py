"""Despacho de mensajes entrantes del agente (D-07, R29): órdenes y *Shadow*, con rutas extensibles.

Punto de extensión de los lotes 06 (jobs `deploy_model`, `rollback_model`, `update_agent`) y 07 (vista instantánea):
registrar una ruta con `register_route(sufijo, manejador)` sin tocar el enrutador.
"""

from __future__ import annotations

import json
from collections.abc import Awaitable, Callable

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
        """Enrutador para `Link(on_message=...)`: órdenes, `get/accepted` y `update/delta` del Shadow."""
        if topic.endswith("/commands"):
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

    async def handle_command(self, raw: bytes) -> None:
        await self.commands.handle(raw)

    async def _ack_sink(self, body: dict) -> None:
        """Encola el acuse como prioritario y lo envía ya si hay ficha; nunca espera dentro del manejador."""
        if self.ctl.clock.is_synchronized():
            topic, now = topic_for(self.config.env, self.node_id, "ack"), self.ctl.clock.now()
            self._outbox.enqueue_urgent(topic, self._build("ack", body, "on_demand"), now)
        await self._outbox.drain()

    async def handle_shadow_get(self, doc: dict) -> None:
        await self.shadow.on_document(doc, partial=False)

    async def handle_shadow_delta(self, doc: dict) -> None:
        await self.shadow.on_document(doc, partial=True)
