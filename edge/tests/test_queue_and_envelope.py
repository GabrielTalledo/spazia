"""C10 (R16) y R17: cola con publicador caído, orden y acuse, purga, queue_high, sobre y UUIDv7."""

from __future__ import annotations

import asyncio
import re
from datetime import UTC, datetime, timedelta

import pytest

from spazia_node.agent import Agent, Controllers
from spazia_node.config import NodeConfig
from spazia_node.envelope import UuidV7Generator, build_message
from spazia_node.hal.simulated import (
    SimulatedBuzzer,
    SimulatedClock,
    SimulatedCountSource,
    SimulatedDisplay,
    SimulatedEnvironmentSensor,
)
from spazia_node.publisher import Publisher
from spazia_node.queue import OutboxQueue

START = datetime(2026, 1, 1, 12, 0, tzinfo=UTC)
UUID7 = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")


class SwitchPublisher(Publisher):
    def __init__(self) -> None:
        self.up = False
        self.sent: list[dict] = []

    async def publish(self, topic: str, payload: dict) -> bool:
        if not self.up:
            return False
        self.sent.append(payload)
        return True


def make_agent(tmp_path, publisher, queue_high=1000):
    clock = SimulatedClock(START)
    ctl = Controllers(
        clock, SimulatedEnvironmentSensor(clock, 1), SimulatedDisplay(), SimulatedBuzzer(), SimulatedCountSource(1)
    )
    queue = OutboxQueue(str(tmp_path / "q.sqlite"))
    return Agent("n-01", NodeConfig(queue_high=queue_high), ctl, queue, publisher), queue, ctl


def test_uuidv7_valid_and_monotonic():
    gen = UuidV7Generator()
    ids = [gen.next(START) for _ in range(5000)]  # mismo milisegundo: el contador conserva el orden
    assert all(UUID7.match(i) for i in ids)
    assert ids == sorted(ids) and len(set(ids)) == len(ids)


def test_envelope_has_no_forbidden_fields_and_rejects_them():
    msg = build_message(UuidV7Generator(), START, 3, "periodic", {"ts": "x"})
    assert msg["v"] == 1 and msg["config_version"] == 3
    assert not {"space_id", "node_id", "kind", "received_at"} & msg.keys()
    for name in ("space_id", "node_id", "kind", "received_at"):
        with pytest.raises(ValueError):
            build_message(UuidV7Generator(), START, 1, "periodic", {name: "x"})


def test_c10_publisher_down_keeps_all_then_sends_in_order(tmp_path):
    pub = SwitchPublisher()
    agent, queue, _ = make_agent(tmp_path, pub)
    for i in range(10):
        agent.emit_event("sensor_fault", {"n": i})
    assert asyncio.run(agent.flush()) == 0 and queue.depth() == 10
    pub.up = True
    assert asyncio.run(agent.flush()) == 10
    assert [m["detail"]["n"] for m in pub.sent] == list(range(10))
    assert queue.depth() == 0


def test_no_deletion_without_ack_and_purge_rules(tmp_path):
    pub = SwitchPublisher()
    agent, queue, ctl = make_agent(tmp_path, pub)
    agent.emit_event("node_started", {})
    assert queue.purge(ctl.clock.now()) == 0 and queue.depth() == 1  # sin acuse no se borra
    pub.up = True
    asyncio.run(agent.flush())
    assert queue.purge(ctl.clock.now()) == 1  # lo confirmado se purga
    pub.up = False
    agent.emit_event("node_started", {})
    assert queue.purge(ctl.clock.now() + timedelta(days=8)) == 1  # lo de más de 7 días también


def test_queue_high_emitted_once_when_threshold_crossed(tmp_path):
    pub = SwitchPublisher()
    agent, queue, _ = make_agent(tmp_path, pub, queue_high=5)
    for _ in range(3):
        asyncio.run(agent.run_minute())
    events = [p for _, _, p in queue.pending() if "code" in p]
    assert [e["code"] for e in events] == ["queue_high"]
    assert queue.depth() >= agent.config.queue_high


def test_wal_mode(tmp_path):
    _, queue, _ = make_agent(tmp_path, SwitchPublisher())
    assert queue._db.execute("PRAGMA journal_mode").fetchone()[0] == "wal"
