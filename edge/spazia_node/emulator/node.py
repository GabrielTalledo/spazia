"""Nodo emulado (D-06, SD-05): el mismo agente con controladores simulados, fallas y escenario aplicados por capa.

`EmulatedNode` avanza de minuto en minuto; la línea de mando y, más adelante, la interfaz web lo reutilizan.
"""

from __future__ import annotations

import asyncio
import random
import tempfile
from datetime import datetime, timedelta
from pathlib import Path

from ..agent import Agent, Controllers
from ..capture.snapshot import ReplySink
from ..capture.wiring import attach as attach_capture
from ..capture.wiring import link_reply_sink
from ..config import NodeConfig
from ..hal.simulated import (
    SimulatedBuzzer,
    SimulatedClock,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from ..queue import OutboxQueue
from ..shadow import shadow_topic
from ..transport import Link
from ..transport.emulation import FaultyPublisher, ShadowRouter
from ..vision.frames import SimulatedFrameSource
from ..vision.zones_shadow import subscriptions as zone_topics
from .faults import FaultPlan, FaultyClock, FaultySensor
from .scenarios import ScenarioState


class SpeedClock(SimulatedClock):
    """Reloj simulado de 1× a 60×: avanza lo simulado y espera `segundos / factor` reales; sin factor no espera."""

    def __init__(self, start: datetime, speed: float | None = None) -> None:
        super().__init__(start)
        self.speed = speed

    async def sleep(self, seconds: float) -> None:
        self._now += timedelta(seconds=seconds)
        await asyncio.sleep(seconds / self.speed if self.speed else 0)


def synthetic_scene(seed: int, scenario: ScenarioState) -> SimulatedFrameSource:
    """Escena sintética con figuras según la afluencia del escenario; no guarda imágenes (INV-07)."""
    crowd = random.Random(seed)
    return SimulatedFrameSource(seed=seed, people=lambda: round(crowd.randint(1, 8) * scenario.crowd()))


class EmulatedNode:
    def __init__(
        self,
        index: int,
        node_id: str,
        start: datetime,
        seed: int,
        plan: FaultPlan,
        scenario: ScenarioState,
        publisher: FaultyPublisher,
        speed: float | None = None,
        baseline_dropouts: bool = True,
        zone_id: str | None = None,
        reply: ReplySink | None = None,  # destino de la imagen censurada; sin él se descarta (canal efímero)
        link: Link | None = None,  # `--mqtt`: recibe órdenes y Shadow y publica la imagen binaria en `snapshots`
        env: str = "dev",
        day_cycle: bool = False,  # en tiempo real el índice UV es cero de noche
    ) -> None:
        self.number = index + 1
        self.node_id = node_id
        self.plan = plan
        self.scenario = scenario
        self.publisher = publisher
        self._start = start
        self.raw_clock = SpeedClock(start, speed)
        clock = FaultyClock(self.raw_clock, self._skew)
        publisher.clock_now = clock.now
        # Sin fallas pedidas se ejercita «sin dato» (INV-03): una variable en el minuto 2 y un conteo omitido.
        dropouts = {"uv_index": {2}} if baseline_dropouts else None
        base_sensor = SimulatedEnvironmentSensor(self.raw_clock, seed + index, dropouts, scenario.offsets, day_cycle)
        sensor = FaultySensor(base_sensor, lambda: self._on("nulls"), lambda: self._on("sensor_failure"))
        counter = SimulatedCountSource(seed + index, {3} if baseline_dropouts else None, scale=scenario.crowd)
        self.display = SimulatedDisplay()
        self.buzzer = SimulatedBuzzer()
        ctl = Controllers(clock, sensor, self.display, self.buzzer, counter)
        self._tmp = tempfile.TemporaryDirectory()
        self.queue = OutboxQueue(str(Path(self._tmp.name) / "queue.sqlite"))
        self.link = link
        routed = ShadowRouter(publisher, link) if link is not None else publisher
        self.agent = Agent(node_id, NodeConfig(env=env), ctl, self.queue, routed, zone_id=zone_id)
        self.frames = synthetic_scene(seed + index, scenario)
        if link is not None:
            link.handler = self.agent.handle_message
            link.extra_topics = (shadow_topic(node_id, "get/accepted"), shadow_topic(node_id, "update/delta"))
            link.extra_topics += zone_topics(node_id)
            reply = reply or link_reply_sink(link)
        self.capture = attach_capture(self.agent, link or publisher, self.frames, reply=reply or self._drop_image)
        self.display.show([f"Nodo {self.number}", "Iniciando"])
        self.agent.emit_event("node_started", {"agent": "spazia_node"})

    async def _drop_image(self, _topic: str, _payload: bytes, _qos: int) -> bool:
        """Como QoS 0 sin suscriptor: con enlace se da por enviada y no queda en ningún sitio (INV-07)."""
        return not self.publisher.disconnected

    def elapsed_minutes(self) -> float:
        """Minutos transcurridos del reloj del emulador (sin el desfase inyectado)."""
        return (self.raw_clock.now() - self._start).total_seconds() / 60

    def _on(self, kind: str) -> bool:
        return self.plan.active(kind, self.number, self.elapsed_minutes())

    def _skew(self) -> float:
        spec = self.plan.find("clock_skew", self.number, self.elapsed_minutes())
        return spec.offset_s if spec else 0.0

    @property
    def link_up(self) -> bool:
        return not self.publisher.disconnected

    def sync_link(self) -> None:
        """Aplica ya el estado del enlace según las fallas vigentes (la interfaz lo consulta entre minutos)."""
        self.publisher.set_disconnected(self._on("disconnect"))

    async def step(self) -> None:
        """Un minuto del emulador con las fallas vigentes; un hueco omite el minuto entero."""
        minute = self.elapsed_minutes()
        self.sync_link()
        self.publisher.duplicating = self._on("duplicates")
        if self._on("gaps"):
            await self.raw_clock.sleep(60)
            return
        await self.agent.run_minute()
        if self.agent.shadow.state.desired is not None or self.link is not None:  # pendientes del Shadow
            await self.agent.pump()
        burst = self.plan.find("burst", self.number, minute)
        if burst:
            await self.publisher.burst(int(burst.rate * 60))

    def close(self) -> None:
        self.queue.close()
        self._tmp.cleanup()
