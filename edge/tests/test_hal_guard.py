"""D-06 e INV-03: una falla de los controladores no tumba el agente (S: reales sin equipo y dobles que fallan)."""

from __future__ import annotations

import json
from datetime import timedelta
from pathlib import Path

from sim import START, RecordingPublisher, StopClock, run_sim, validators

from spazia_node import service
from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.queue import OutboxQueue

EXAMPLE = Path(__file__).resolve().parents[1] / "deploy" / "node.example.json"


class FlakySensor(SimulatedEnvironmentSensor):
    """Sensor que lanza un error de bus en las lecturas de un intervalo de minutos y luego se recupera."""

    def __init__(self, clock, broken: tuple[int, int]) -> None:
        super().__init__(clock)
        self.at = clock
        self.broken = broken

    def read(self) -> dict[str, float | None]:
        minute = int((self.at.now() - START).total_seconds() // 60)
        if self.broken[0] <= minute < self.broken[1]:
            raise OSError("i2c_timeout")
        return super().read()


class BrokenCounter(SimulatedCountSource):
    def capture(self):
        raise RuntimeError("camera_timeout")


def _run(tmp_path: Path, ctl: Controllers, config: NodeConfig, minutes: int) -> RecordingPublisher:
    publisher = RecordingPublisher(ctl.clock)
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    agent = Agent("node-0001", config, ctl, queue, publisher, state_dir=tmp_path / "state")
    run_sim(agent.run())  # sin excepción: el bucle llega al final del tiempo simulado
    agent.commands.close()
    queue.close()
    assert ctl.clock.now() >= START + timedelta(minutes=minutes)
    return publisher


def _check_contract(publisher: RecordingPublisher) -> None:
    checks = validators()
    for _, topic, payload in publisher.sent:
        kind = topic.rsplit("/", 1)[1]
        if kind in checks:
            assert not list(checks[kind].iter_errors(payload)), (kind, payload)


def test_d06_inv03_example_node_with_real_controllers_without_hardware_keeps_running(tmp_path):
    settings = json.loads(EXAMPLE.read_text(encoding="utf-8")) | {"state_dir": str(tmp_path)}
    config = NodeConfig.from_dict(settings)
    clock = StopClock(end=START + timedelta(minutes=3))
    ctl = service.build_controllers(config, tmp_path, clock)
    publisher = _run(tmp_path, ctl, config, 3)
    faults = [e for e in publisher.of_kind("event") if e["code"] == "sensor_fault"]
    assert faults and len({e["detail"]["sensor"] for e in faults}) == len(faults)  # una vez por controlador
    values = [m["values"] for r in publisher.of_kind("readings") for m in r["readings"]]
    stats = [s for minute in values for s in minute.values()]
    assert stats and all(s["n"] == 0 and s["mean"] is None for s in stats)  # nulos con n = 0, nunca 0
    _check_contract(publisher)


def test_d06_inv03_sensor_and_counter_exceptions_become_events_and_nulls(tmp_path):
    clock = StopClock(end=START + timedelta(minutes=6))
    ctl = Controllers(clock, FlakySensor(clock, broken=(1, 3)), SimulatedDisplay(), SimulatedBuzzer(), BrokenCounter())
    publisher = _run(tmp_path, ctl, NodeConfig(), 6)
    events = publisher.of_kind("event")
    sensor = [e for e in events if e["code"] == "sensor_fault"]
    camera = [e for e in events if e["code"] == "camera_fault"]
    assert len(sensor) == 1 and "i2c_timeout" in sensor[0]["detail"]["error"]  # una sola vez por racha
    assert len(camera) == 1 and camera[0]["detail"]["sensor"] == "count_source"
    counts = [c for o in publisher.of_kind("occupancy") for c in o["counts"]]
    assert counts and all(c["count"] is None and c["quality"] == "error" for c in counts)
    minutes = [m for r in publisher.of_kind("readings") for m in r["readings"]]
    assert any(s["n"] > 0 for m in minutes for s in m["values"].values())  # tras la racha vuelve a medir
    _check_contract(publisher)
