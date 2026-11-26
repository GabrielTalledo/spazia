"""R35 y 06 §9: sumidero local con el cuerpo de la regla de SPEC-007, reposición histórica y límite de tasa."""

from __future__ import annotations

import asyncio
import json
from datetime import UTC, datetime

import pytest
from test_emulator_contracts import _validators

from spazia_node.emulator import FleetSettings, run_fleet
from spazia_node.emulator.cli import main
from spazia_node.transport.emulation import BackfillPublisher, FaultyPublisher, RatePublisher
from spazia_node.transport.local_queue import LocalQueuePublisher, rule_body

NOW = datetime(2026, 3, 1, 10, 7, 30, tzinfo=UTC)


class Recorder:
    def __init__(self):
        self.items: list[tuple[str, dict]] = []

    async def publish(self, topic, payload):
        self.items.append((topic, payload))
        return True


def collect(settings: FleetSettings) -> list[dict]:
    bodies: list[str] = []

    async def sender(body: str) -> None:
        bodies.append(body)

    settings.sender = sender
    settings.now = lambda: NOW
    asyncio.run(run_fleet(settings))
    return [json.loads(b) for b in bodies]


def test_local_queue_body_matches_rule_and_schemas():
    validators = _validators()
    bodies = collect(FleetSettings(nodes=2, minutes=3, sink="local-queue", queue_url="http://x/q", node_ids=["a", "b"]))
    assert bodies
    for body in bodies:
        node_id, kind, received = body.pop("node_id"), body.pop("kind"), body.pop("received_at")
        assert node_id in ("a", "b") and isinstance(received, int)
        assert not list(validators[kind].iter_errors(body))
        assert body["sent_at"] == "2026-03-01T10:07:30Z"  # reloj real, nunca el simulado


def test_rule_body_takes_node_and_kind_from_topic():
    body = rule_body("$aws/rules/tesis_spazia_dev_ingest/v1/n1/readings", {"v": 1}, 5)
    assert body == {"v": 1, "node_id": "n1", "kind": "readings", "received_at": 5}


def test_queue_failure_leaves_message_unacked():
    async def broken(_: str) -> None:
        raise OSError("sin cola")

    assert asyncio.run(LocalQueuePublisher(broken).publish("a/b/c/event", {})) is False


def test_backfill_one_day_in_file_marks_reason_and_stays_in_the_past(tmp_path):
    settings = FleetSettings(nodes=1, out=tmp_path, backfill_days=1, now=lambda: NOW)
    asyncio.run(run_fleet(settings))
    lines = [json.loads(x) for x in (tmp_path / "emu-node-01.jsonl").read_text(encoding="utf-8").splitlines()]
    data = [i for i in lines if i["topic"].rsplit("/", 1)[1] in ("readings", "occupancy")]
    assert len(data) == 2 * 1440
    assert {i["payload"]["reason"] for i in data} == {"backfill"}
    last_ts = max(m["ts"] for i in data if "readings" in i["payload"] for m in i["payload"]["readings"])
    assert last_ts < "2026-03-01T10:08:00Z"


def test_rate_publisher_spaces_messages_to_four_per_second():
    clock = {"t": 0.0}
    waits: list[float] = []

    async def sleep(seconds: float) -> None:
        waits.append(seconds)
        clock["t"] += seconds

    sink = Recorder()
    paced = RatePublisher(sink, 4.0, lambda: clock["t"], sleep)

    async def go():
        for _ in range(9):
            await paced.publish("a/b/c/readings", {})

    asyncio.run(go())
    assert clock["t"] == pytest.approx(8 * 0.25)
    assert len(sink.items) == 9 and all(w == pytest.approx(0.25) for w in waits)


def test_backfill_publisher_only_touches_history_kinds():
    sink = Recorder()
    pub = BackfillPublisher(sink)

    async def go():
        await pub.publish("a/b/c/readings", {"reason": "periodic"})
        await pub.publish("a/b/c/event", {"reason": "on_change"})

    asyncio.run(go())
    assert [p["reason"] for _, p in sink.items] == ["backfill", "on_change"]


def test_disconnect_returns_no_ack_and_burst_uses_new_ids():
    sink = Recorder()
    faulty = FaultyPublisher(sink, lambda: NOW)

    async def go():
        assert await faulty.publish("a/b/c/heartbeat", {"msg_id": "x", "sent_at": "s"})
        assert await faulty.burst(3) == 3
        faulty.set_disconnected(True)
        assert await faulty.publish("a/b/c/heartbeat", {}) is False
        assert await faulty.burst(3) == 0

    asyncio.run(go())
    ids = [p["msg_id"] for _, p in sink.items]
    assert len(ids) == 4 and len(set(ids)) == 4


def test_local_queue_requires_url_and_ui_extension_point(tmp_path, capsys):
    assert main(["--sink", "local-queue", "--out", str(tmp_path)]) != 0
    assert "--queue-url" in capsys.readouterr().err
