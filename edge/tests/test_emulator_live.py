"""Defecto QA de `/current` (CP-06, D-05, DLT-034): datos frescos y ocupación coherentes del nodo y del emulador.

Fuera de `schedule.active` el agente agrupa lecturas cada 300 s y no publica ocupación (por diseño); con el horario que
fija el Shadow `config` publica un minuto por mensaje y ocupación cada minuto. El emulador corre sin fin en tiempo real.
"""

from __future__ import annotations

import asyncio
from datetime import timedelta

import pytest
from sim import START, StopClock, run_sim
from test_agent_cadence import build

from spazia_node.config import NodeConfig
from spazia_node.emulator import FleetSettings
from spazia_node.emulator.cli import main
from spazia_node.emulator.fleet import _run, build_fleet, start_time
from spazia_node.shadow import apply_desired

NIGHT = START.replace(hour=3, minute=30) + timedelta(days=1)  # 22:30 en Lima: fuera del horario por omisión


def _night_run(tmp_path, config: NodeConfig):
    clock = StopClock(NIGHT, end=NIGHT + timedelta(minutes=30))
    agent, pub, _ = build(tmp_path, clock, config=config)
    run_sim(agent.run())
    return pub


def test_off_schedule_agent_batches_readings_and_sends_no_occupancy(tmp_path):
    pub = _night_run(tmp_path, NodeConfig())
    assert not pub.of_kind("occupancy")
    assert all(len(p["readings"]) == 5 for p in pub.of_kind("readings")[1:])


def test_shadow_all_day_schedule_gives_fresh_minutes_and_occupancy_with_counts(tmp_path):
    config = apply_desired(NodeConfig(), {"version": 2, "schedule": {"active": "00:00-24:00"}})
    pub = _night_run(tmp_path, config)
    readings, occupancy = pub.of_kind("readings"), pub.of_kind("occupancy")
    assert len(readings) >= 28 and all(len(p["readings"]) == 1 for p in readings)  # `/current` no envejece 5 min
    counts = [c["count"] for o in occupancy for c in o["counts"]]
    assert len(counts) >= 28 and all(c is not None for c in counts)


def test_continuous_mode_starts_at_the_real_clock_with_any_sink():
    settings = FleetSettings(continuous=True, speed=1.0, now=lambda: NIGHT.replace(second=42))
    assert start_time(settings) == NIGHT


class _Node:
    def __init__(self, stop_after: int) -> None:
        self.steps, self.closed, self._stop = 0, False, stop_after

    async def step(self) -> None:
        self.steps += 1
        if self.steps == self._stop:
            raise asyncio.CancelledError

    def close(self) -> None:
        self.closed = True


def test_continuous_run_goes_past_the_minutes_until_stopped_and_closes_the_node():
    node = _Node(stop_after=25)
    with pytest.raises(asyncio.CancelledError):
        asyncio.run(_run(node, minutes=5, continuous=True))
    assert node.steps == 25 and node.closed


@pytest.mark.parametrize("args", [["--continuous", "--speed", "5"], ["--continuous", "--backfill", "2"]])
def test_continuous_rejects_accelerated_or_backfill_runs(tmp_path, args):
    assert main([*args, "--out", str(tmp_path / "x")]) != 0
    assert not (tmp_path / "x").exists()


@pytest.mark.parametrize(("hour_utc", "low", "high"), [(3, 0.0, 0.0), (17, 3.9, 6.0)])  # 22:00 y 12:00 de Perú
def test_continuous_run_has_no_uv_at_night(tmp_path, hour_utc, low, high):
    moment = NIGHT.replace(hour=hour_utc, minute=0, second=0, microsecond=0)
    node = build_fleet(FleetSettings(continuous=True, speed=1.0, out=tmp_path, now=lambda: moment))[0]
    try:
        sample = node.agent.ctl.sensor.read()
    finally:
        node.close()
    assert low <= sample["uv_index"] <= high
