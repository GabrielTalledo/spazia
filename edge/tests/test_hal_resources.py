"""HAL, latido y presupuesto de recursos (R33, R34, INV-07, RNF-14, RNF-15). Frontera S en todas: controladores
simulados y reloj acelerado; la medición en el equipo real queda para PV-09.
"""

from __future__ import annotations

import asyncio
import json
import re
import time
from datetime import timedelta
from pathlib import Path

from sim import START, RecordingPublisher, StopClock, run_sim, validators

from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.envelope import UuidV7Generator, utc_iso
from spazia_node.hal import base, real, simulated
from spazia_node.queue import OutboxQueue
from spazia_node.telemetry import HealthProbe, rss_mb

PACKAGE = Path(__file__).resolve().parents[1] / "spazia_node"
IMAGE_MAGIC = (b"\xff\xd8\xff", b"\x89PNG", b"GIF8", b"BM", b"RIFF", b"\x00\x00\x00\x0cjP")
IMAGE_TEXT = re.compile(r"data:image|^/9j/|^iVBOR", re.IGNORECASE)


def _agent(tmp_path: Path, clock: StopClock, publisher: RecordingPublisher, **parts) -> Agent:
    ctl = Controllers(
        clock,
        parts.get("sensor") or simulated.SimulatedEnvironmentSensor(clock, seed=3),
        simulated.SimulatedDisplay(),
        simulated.SimulatedBuzzer(),
        parts.get("counter") or simulated.SimulatedCountSource(seed=3, skipped_at={5}),
        **({"health": parts["health"]} if "health" in parts else {}),
    )
    queue = OutboxQueue(str(tmp_path / "queue.sqlite"))
    return Agent("node-0001", NodeConfig(), ctl, queue, publisher, state_dir=tmp_path / "state")


def _strings(value):
    if isinstance(value, dict):
        for item in value.values():
            yield from _strings(item)
    elif isinstance(value, list):
        for item in value:
            yield from _strings(item)
    elif isinstance(value, str):
        yield value


def test_r34_each_of_the_five_interfaces_has_real_and_simulated_controller():
    pairs = {
        base.Clock: (real.SystemClock, simulated.SimulatedClock),
        base.EnvironmentSensor: (real.RealEnvironmentSensor, simulated.SimulatedEnvironmentSensor),
        base.Display: (real.RealDisplay, simulated.SimulatedDisplay),
        base.Buzzer: (real.RealBuzzer, simulated.SimulatedBuzzer),
        base.CountSource: (real.RealCountSource, simulated.SimulatedCountSource),
    }
    for interface, controllers in pairs.items():
        assert all(issubclass(c, interface) for c in controllers), interface.__name__


def test_r33_counting_day_leaves_no_images_on_disk_or_in_topics(tmp_path, monkeypatch):
    monkeypatch.chdir(tmp_path)
    clock = StopClock(end=START + timedelta(hours=15))  # jornada activa de 07:00 a 22:00 (hora de Lima)
    publisher = RecordingPublisher(clock)
    agent = _agent(tmp_path, clock, publisher)
    cmd = {"v": 1, "command_id": UuidV7Generator().next(START), "type": "capture_snapshot", "attempt": 1}
    cmd |= {"issued_at": utc_iso(START), "expires_at": utc_iso(START + timedelta(seconds=60))}
    asyncio.run(agent.handle_command(json.dumps(cmd | {"params": {"max_width_px": 320}}).encode()))
    run_sim(agent.run())
    agent.commands.close()
    agent.queue.close()
    counts = [c for p in publisher.of_kind("occupancy") for c in p["counts"]]
    assert len(counts) >= 15 * 60 - 1
    assert all(c["count"] is None or isinstance(c["count"], int) for c in counts)
    assert ("failed", "unsupported") in [(a["state"], a["code"]) for a in publisher.of_kind("ack")]
    assert not any(IMAGE_TEXT.search(s) for _, _, p in publisher.sent for s in _strings(p))
    files = [p for p in tmp_path.rglob("*") if p.is_file()]
    assert not [p for p in files if p.read_bytes()[:4].startswith(IMAGE_MAGIC)]


def test_r33_operating_path_has_no_image_writers():
    """Ningún módulo del agente abre la cámara para guardar ni escribe imágenes (INV-07)."""
    forbidden = re.compile(r"imwrite|\.(jpe?g|png|bmp|webp)\b|picamera|import cv2|from PIL", re.IGNORECASE)
    hits = [p.name for p in PACKAGE.rglob("*.py") if forbidden.search(p.read_text(encoding="utf-8"))]
    assert hits == []


class FixedHealth(HealthProbe):
    def sample(self) -> dict:
        return {
            "cpu_pct": 7.5,
            "mem_pct": 41.0,
            "disk_pct": 18.0,
            "soc_temp_c": 61.2,
            "throttled": True,
            "link_type": "wifi",
            "rssi_dbm": -67,
        }


def test_r34_heartbeat_carries_health_queue_versions_and_counting_metrics(tmp_path):
    checks = validators()
    for counter, has_camera in ((None, True), (real.RealCountSource(), False)):
        clock = StopClock(end=START + timedelta(minutes=6))
        publisher = RecordingPublisher(clock)
        (tmp_path / str(has_camera)).mkdir()
        agent = _agent(tmp_path / str(has_camera), clock, publisher, health=FixedHealth(), counter=counter)
        run_sim(agent.run())
        beats = publisher.of_kind("heartbeat")
        assert len(beats) >= 2 and all(not list(checks["heartbeat"].iter_errors(b)) for b in beats)
        last = beats[-1]
        assert (last["soc_temp_c"], last["throttled"], last["rssi_dbm"]) == (61.2, True, -67)
        assert last["uptime_s"] > 0 and last["queue_depth"] >= 0
        assert (last["model_version"] is not None) == has_camera
        assert (last["valid_capture_ratio"] is not None) == has_camera
        agent.commands.close()
        agent.queue.close()


def test_rnf15_simulated_agent_30_min_stays_within_cpu_and_memory_budget(tmp_path):
    """MEDIDO en local: CPU de proceso por 30 min de operación simulada y RSS al final [SUPUESTO hasta PV-09]."""
    clock = StopClock(end=START + timedelta(minutes=30))
    agent = _agent(tmp_path, clock, RecordingPublisher(clock))
    cpu_start = time.process_time()
    run_sim(agent.run())
    cpu_pct = 100.0 * (time.process_time() - cpu_start) / (30 * 60)
    rss = rss_mb()
    agent.commands.close()
    agent.queue.close()
    print(f"RNF-15 MEDIDO local: cpu={cpu_pct:.3f} % rss={rss:.1f} MB")
    assert cpu_pct <= 10.0
    assert 0 < rss <= 150.0
