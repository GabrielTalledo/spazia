"""Emulador por línea de comandos (D-06, SD-05): el mismo agente con controladores simulados para N nodos.

Uso: python -m spazia_node.emulator --nodes 3 --minutes 5 --seed 1 --out out/
"""

from __future__ import annotations

import argparse
import asyncio
import tempfile
from datetime import UTC, datetime
from pathlib import Path

from .agent import Agent, Controllers
from .config import NodeConfig
from .hal.simulated import (
    SimulatedBuzzer,
    SimulatedClock,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from .publisher import FilePublisher
from .queue import OutboxQueue

START = datetime(2026, 1, 1, 12, 0, 0, tzinfo=UTC)


async def run_node(index: int, minutes: int, seed: int, out: Path) -> Path:
    node_id = f"emu-node-{index + 1:02d}"
    clock = SimulatedClock(START)
    # Cada nodo pierde las muestras de una variable en el minuto 2 para ejercitar «sin dato» (INV-03).
    sensor = SimulatedEnvironmentSensor(clock, seed + index, dropouts={"uv_index": {2}})
    counter = SimulatedCountSource(seed + index, skipped_at={3})
    ctl = Controllers(clock, sensor, SimulatedDisplay(), SimulatedBuzzer(), counter)
    config = NodeConfig()
    target = out / f"{node_id}.jsonl"
    target.unlink(missing_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        queue = OutboxQueue(str(Path(tmp) / "queue.sqlite"))
        agent = Agent(node_id, config, ctl, queue, FilePublisher(target))
        agent.emit_event("node_started", {"agent": "spazia_node"})
        for _ in range(minutes):
            await agent.run_minute()
        queue.close()
    return target


async def run_fleet(nodes: int, minutes: int, seed: int, out: Path) -> list[Path]:
    return list(await asyncio.gather(*(run_node(i, minutes, seed, out) for i in range(nodes))))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(prog="spazia_node.emulator", description="Emulador de nodos de Spazia")
    parser.add_argument("--nodes", type=int, default=3)
    parser.add_argument("--minutes", type=int, default=5)
    parser.add_argument("--seed", type=int, default=1)
    parser.add_argument("--out", type=Path, default=Path("out"))
    args = parser.parse_args(argv)
    files = asyncio.run(run_fleet(args.nodes, args.minutes, args.seed, args.out))
    print(f"{len(files)} nodos emulados; salida en {args.out}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
