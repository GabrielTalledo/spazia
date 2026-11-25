"""Utilerías de las pruebas del agente: reloj simulado con tope, publicador grabador y validadores de contrato (S)."""

from __future__ import annotations

import asyncio
import importlib.util
import json
import sys
from collections.abc import Callable
from datetime import UTC, datetime, timedelta
from pathlib import Path

from jsonschema import Draft202012Validator

from spazia_node.hal.simulated import SimulatedClock
from spazia_node.publisher import Publisher

HARNESS = Path(__file__).resolve().parents[2] / "contracts" / "harness"
START = datetime(2026, 1, 5, 12, 0, tzinfo=UTC)  # 07:00 en Lima: arranca el horario activo


class SimulationEnd(Exception):
    pass


class StopClock(SimulatedClock):
    """Reloj simulado que corta la simulación al llegar a `end` y deja intervenir en cada espera con `hook`."""

    def __init__(self, start: datetime = START, end: datetime | None = None, hook: Callable | None = None) -> None:
        super().__init__(start)
        self.end = end
        self.hook = hook
        self.drift = 0.0  # segundos que cada espera se pasa de largo

    async def sleep(self, seconds: float) -> None:
        await super().sleep(seconds + self.drift)
        if self.hook:
            self.hook(self)
        if self.end is not None and self.now() >= self.end:
            raise SimulationEnd


def run_sim(coro) -> None:
    async def runner() -> None:
        try:
            await coro
        except SimulationEnd:
            pass

    asyncio.run(runner())


class RecordingPublisher(Publisher):
    def __init__(self, clock: SimulatedClock) -> None:
        self.clock = clock
        self.up = True
        self.sent: list[tuple[datetime, str, dict]] = []

    async def publish(self, topic: str, payload: dict) -> bool:
        if not self.up:
            return False
        self.sent.append((self.clock.now(), topic, json.loads(json.dumps(payload))))
        return True

    def of_kind(self, kind: str) -> list[dict]:
        return [p for _, t, p in self.sent if t.endswith("/" + kind)]


NODE_KINDS = ("readings", "occupancy", "heartbeat", "event", "ack")


def validators(kinds: tuple[str, ...] = NODE_KINDS) -> dict[str, Draft202012Validator]:
    sys.path.insert(0, str(HARNESS))
    try:
        spec = importlib.util.spec_from_file_location("contracts_harness_sim", HARNESS / "run.py")
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
    finally:
        sys.path.remove(str(HARNESS))
    by_id, registry = module.load_schemas()
    return {k: Draft202012Validator(module.schema_for(k, by_id), registry=registry) for k in kinds}


def contract_examples(kind: str) -> list[tuple[str, dict, bool]]:
    """Ejemplos de `contracts/examples/<kind>` como (nombre, documento, válido)."""
    base = HARNESS.parent / "examples" / kind
    return [
        (path.name, json.loads(path.read_text(encoding="utf-8")), folder == "valid")
        for folder in ("valid", "invalid")
        for path in sorted((base / folder).glob("*.json"))
    ]


def minutes(start: datetime, count: int) -> list[str]:
    return [(start + timedelta(minutes=i)).strftime("%Y-%m-%dT%H:%M:00Z") for i in range(count)]


def settle(agent, clock, steps: int = 400) -> None:
    """Fuera de los manejadores: avanza el reloj y envía lo pendiente al ritmo del cubo (pico de R27)."""

    async def go() -> None:
        for _ in range(steps):
            await agent.pump()
            if not agent._outbox.urgent and not agent.shadow.due and not agent.queue.depth():
                return
            await clock.sleep(0.25)

    asyncio.run(go())
