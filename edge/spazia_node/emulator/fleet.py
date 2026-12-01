"""Flota del emulador (D-06, 06 §9): de 1 a 50 nodos en un proceso, con sumidero a archivo o a la cola local.

El reloj acelerado solo gobierna el modo local; con la cola local `sent_at` es siempre el reloj real (03 L579).
"""

from __future__ import annotations

import asyncio
import random
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime, timedelta
from pathlib import Path

from ..hal.real import SystemClock
from ..publisher import FilePublisher, Publisher
from ..transport import Link
from ..transport.emulation import BackfillPublisher, FaultyPublisher, RatePublisher
from ..transport.local_queue import LocalQueuePublisher, Sender, boto_sender
from .faults import FaultPlan, FaultSpec
from .node import EmulatedNode
from .scenarios import DEFAULT_SCENARIO, ScenarioState

MAX_NODES = 50  # más allá, el generador de carga sin interfaz (DLT-012)
START = datetime(2026, 1, 1, 12, 0, 0, tzinfo=UTC)
MINUTES_PER_DAY = 1440


@dataclass
class FleetSettings:
    nodes: int = 3
    minutes: int = 5
    seed: int = 1
    out: Path = Path("out")
    scenario: str = DEFAULT_SCENARIO
    faults: list[FaultSpec] = field(default_factory=list)
    speed: float | None = None
    sink: str = "file"
    queue_url: str | None = None
    node_ids: list[str] | None = None
    zone_ids: list[str] | None = None  # zona real de cada nodo (sin ella el núcleo descarta el conteo)
    backfill_days: int | None = None
    # Sin fin y en tiempo real: la plataforma ve datos frescos y continuos (defecto de `/current` entre lotes).
    continuous: bool = False
    sender: Sender | None = None  # inyectable en pruebas; por defecto SQS por `queue_url`
    now: Callable[[], datetime] = lambda: datetime.now(UTC)  # noqa: E731
    mqtt_url: str | None = None  # `ws://localhost:9001`: órdenes, Shadow e imagen por el broker local (CP-22)
    env: str = "dev"
    desired: dict | None = None  # node-config/2 inicial, como si llegara por `get/accepted` (p. ej. visión activa)

    @property
    def total_minutes(self) -> int:
        return self.backfill_days * MINUTES_PER_DAY if self.backfill_days else self.minutes


def start_time(settings: FleetSettings) -> datetime:
    """Inicio del reloj simulado: fijo en archivo; con cola local, atrás para que `ts` no pase del reloj real."""
    now = settings.now().replace(second=0, microsecond=0)
    if settings.continuous:  # tiempo real con cualquier sumidero: `ts` coincide con el reloj
        return now
    if settings.backfill_days:
        return now - timedelta(days=settings.backfill_days)
    if settings.sink == "local-queue":
        return now if settings.speed == 1 else now - timedelta(minutes=settings.minutes)
    return START


def node_id_for(settings: FleetSettings, index: int) -> str:
    return settings.node_ids[index] if settings.node_ids else f"emu-node-{index + 1:02d}"


def build_publisher(settings: FleetSettings, index: int, sender: Sender | None) -> FaultyPublisher:
    inner: Publisher
    if settings.sink == "local-queue":
        inner = LocalQueuePublisher(sender, settings.now)  # type: ignore[arg-type]
        if settings.backfill_days:
            inner = RatePublisher(inner)  # ≤ 4 mensajes por segundo y nodo (DLT-028)
    else:
        target = settings.out / f"emu-node-{index + 1:02d}.jsonl"
        target.unlink(missing_ok=True)
        inner = FilePublisher(target)
    if settings.backfill_days:
        inner = BackfillPublisher(inner)
    return FaultyPublisher(inner)


def build_link(settings: FleetSettings, node_id: str) -> Link | None:
    """Enlace al broker local por WebSocket; su reloj es el real (las esperas de reconexión no mueven el simulado)."""
    if not settings.mqtt_url:
        return None
    from ..transport.websocket import WebSocketTransport

    url = settings.mqtt_url
    return Link(WebSocketTransport(url), SystemClock(), random.Random(), url, node_id, env=settings.env)


def build_fleet(settings: FleetSettings, plan: FaultPlan | None = None) -> list[EmulatedNode]:
    if not 1 <= settings.nodes <= MAX_NODES:
        raise ValueError(f"la flota admite de 1 a {MAX_NODES} nodos; para más use el generador de carga")
    plan = plan or FaultPlan(settings.faults)
    sender = settings.sender
    if settings.sink == "local-queue" and sender is None:
        if not settings.queue_url:
            raise ValueError("el sumidero local-queue necesita --queue-url")
        sender = boto_sender(settings.queue_url)
    start = start_time(settings)
    return [
        EmulatedNode(
            i,
            node_id_for(settings, i),
            start,
            settings.seed,
            plan,
            ScenarioState(settings.scenario),
            build_publisher(settings, i, sender),
            settings.speed,
            baseline_dropouts=not plan.specs,
            zone_id=settings.zone_ids[i] if settings.zone_ids else None,
            link=build_link(settings, node_id_for(settings, i)),
            env=settings.env,
            day_cycle=settings.continuous,
        )
        for i in range(settings.nodes)
    ]


async def _run(node: EmulatedNode, minutes: int, continuous: bool = False, desired: dict | None = None) -> None:
    node_link, capture = getattr(node, "link", None), getattr(node, "capture", None)
    link = asyncio.ensure_future(node_link.run()) if node_link is not None else None
    try:
        if desired is not None:
            await node.agent.handle_shadow_get({"state": {"desired": desired}})
        done = 0
        while continuous or done < minutes:
            await node.step()
            done += 1
        if capture is not None:
            await capture.validation.wait()  # una validación en curso termina antes de cerrar la cola
    finally:
        if link is not None:
            await node_link.stop()
            link.cancel()
            await asyncio.gather(link, return_exceptions=True)
        node.close()


async def run_fleet(settings: FleetSettings) -> list[Path]:
    """Corre la flota completa y devuelve los archivos de salida (vacío con la cola local)."""
    nodes = build_fleet(settings)
    runs = (_run(node, settings.total_minutes, settings.continuous, settings.desired) for node in nodes)
    await asyncio.gather(*runs)
    if settings.sink != "file":
        return []
    return [settings.out / f"emu-node-{i + 1:02d}.jsonl" for i in range(settings.nodes)]
