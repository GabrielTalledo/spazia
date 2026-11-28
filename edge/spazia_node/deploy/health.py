"""Salud tras conmutar (SPEC-023 R10, INV-12): el servicio en marcha debe publicar un conteo antes del plazo.

El conteo se pide aparte de la agenda: fuera del horario activo el agente no publica y una versión sana no debe
revertirse por la hora. El conteo queda en la cola local; la salud no depende del enlace.
"""

from __future__ import annotations

from ..hal.base import is_available

HEALTH_TIMEOUT_S = 120.0
PROBE_EVERY_S = 10.0


class AgentHealth:
    def __init__(self, agent, timeout_s: float = HEALTH_TIMEOUT_S, every_s: float = PROBE_EVERY_S) -> None:
        self.agent = agent
        self.timeout_s = timeout_s
        self.every_s = every_s

    def _publish_once(self, kind: str) -> bool:
        agent = self.agent
        if not agent.ctl.clock.is_synchronized():
            return False
        if kind == "agent" and not is_available(agent.ctl.counter):  # nodo sin cámara: basta el latido
            agent._emit("heartbeat", agent._heartbeat_body(agent.queue.depth()), "on_change")
            return True
        entry, _ = agent._occupancy_entry()
        if entry["count"] is None:
            return False
        agent._emit("occupancy", {"counts": [entry]}, "on_change")
        return True

    async def __call__(self, kind: str) -> bool:
        # Se cuenta el tiempo esperado, no la diferencia de relojes: un ajuste de hora no acorta ni alarga el plazo.
        waited = 0.0
        while True:
            try:
                if self._publish_once(kind):
                    return True
            except Exception:  # noqa: S110 - un fallo del conteo cuenta como intento no sano
                pass
            if waited >= self.timeout_s:
                return False
            await self.agent.ctl.clock.sleep(self.every_s)
            waited += self.every_s
